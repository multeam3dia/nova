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
                if (raw in ownMessages) raw else DEFAULT
            }
        }
    }

    /** True when a name could not be resolved, also inside a wrapper error. */
    fun isDnsProblem(t: Throwable): Boolean {
        val seen = HashSet<Throwable>()
        var current: Throwable? = t
        while (current != null && seen.add(current)) {
            if (current is UnknownHostException) return true
            current = current.cause
        }
        return false
    }

    private const val DEFAULT = "Etwas hat nicht geklappt. Bitte nochmal versuchen."

    /**
     * Only our own texts pass. Any other message, e.g. an English one from a
     * library, stays hidden behind the generic text.
     */
    private val ownMessages = setOf(
        "Kein Stream gefunden.",
        "Kein Abspiel-Link auf dieser Seite.",
        "Die Weiterleitung hat nicht geklappt.",
        "Kein Anbieter auf dieser Seite."
    )
}
