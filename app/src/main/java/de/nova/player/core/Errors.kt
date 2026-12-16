package de.nova.player.core

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Turns any error into a short text for the user. The text never shows the
 * source, a hoster name or a link.
 */
object Errors {

    fun message(t: Throwable): String {
        if (t is HttpError) return when (t.code) {
            401, 403 -> "Die Seite ist gerade gesperrt."
            404 -> "Die Seite wurde nicht gefunden."
            408, 504 -> "Die Antwort dauert zu lange."
            429 -> "Zu viele Anfragen. Bitte kurz warten."
            in 500..599 -> "Die Seite hat gerade ein Problem."
            else -> "Die Seite antwortet mit Fehler ${t.code}."
        }
        return when (t) {
            is UnknownHostException -> "Kein Netz. Bitte die Verbindung prüfen."
            is SocketTimeoutException -> "Die Antwort dauert zu lange."
            is ConnectException -> "Keine Verbindung zur Seite."
            is SSLException -> "Die Verbindung ist nicht sicher."
            else -> {
                val raw = t.message?.trim().orEmpty()
                if (raw.isNotEmpty() && safe(raw)) raw
                else "Etwas hat nicht geklappt. Bitte nochmal versuchen."
            }
        }
    }

    /** True when a message is short and shows no link, path or source name. */
    private fun safe(text: String): Boolean {
        val lower = text.lowercase()
        if (lower.contains("http") || lower.contains("www.") || lower.contains("://")) return false
        if (lower.contains("/") || lower.contains("\\")) return false
        val hidden = listOf(
            "filmo", "aniworld", "serienstream", "voe", "filemoon", "vidmoly",
            "doodstream", "hoster", "anbieter", "quelle", "url"
        )
        return hidden.none { lower.contains(it) }
    }
}
