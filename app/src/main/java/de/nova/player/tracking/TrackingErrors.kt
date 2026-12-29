package de.nova.player.tracking

import de.nova.player.core.HttpError
import java.io.IOException

/** Short, safe messages for reports and settings. Never include request data. */
object TrackingErrors {
    private val httpCode = Regex("""\bHTTP\s+(\d{3})\b""")
    // Stored details come from our own status texts. Only allow short plain text.
    private val safeDetail = Regex("""^[\p{L}\p{N}][\p{L}\p{N} .:\-]{0,79}$""")
    private val secretWord = Regex(
        """(?i)\b(?:apikey|access_token|refresh_token|client_id|client_secret|secret|token|bearer)\b"""
    )
    private val serviceLabels = TrackingService.entries.map { label(it) }

    fun publicMessage(service: TrackingService, throwable: Throwable): String =
        publicMessage(service.name, throwable)

    fun publicMessage(serviceName: String?, stored: String?): String {
        val label = label(serviceName)
        val text = stored?.trim().orEmpty()
        if (text.isEmpty()) return "$label: Fehler"
        val code = httpCode.find(text)?.groupValues?.get(1)
        if (code != null) return "$label: HTTP $code"
        val detail = safeDetailOf(text) ?: return "$label: Fehler"
        if (detail.startsWith("$label ", ignoreCase = true)) return detail
        return "$label: $detail"
    }

    fun publicMessage(serviceName: String?, throwable: Throwable): String {
        val label = label(serviceName)
        val code = when (throwable) {
            is HttpError -> throwable.code.takeIf { it > 0 }
            is TrackingApiException -> throwable.status.takeIf { it > 0 }
            else -> null
        }
        if (code != null) return "$label: HTTP $code"
        if (throwable is TrackingApiException) {
            val detail = throwable.message?.let { safeDetailOf(it) }
            if (detail != null) {
                return if (detail.startsWith("$label ", ignoreCase = true)) detail else "$label: $detail"
            }
        }
        if (isNetworkFailure(throwable)) return "$label: Netzwerkfehler"
        return "$label: Fehler"
    }

    /** Only short plain text from our own code passes; generic "Fehler" stays hidden. */
    private fun safeDetailOf(text: String): String? {
        if (!safeDetail.matches(text) || secretWord.containsMatchIn(text)) return null
        val detail = serviceLabels
            .firstOrNull { text.startsWith("$it:", ignoreCase = true) }
            ?.let { text.substringAfter(':').trim() }
            ?: text
        if (detail.isBlank() || detail.equals("Fehler", ignoreCase = true)) return null
        return detail
    }

    private fun isNetworkFailure(t: Throwable): Boolean {
        val seen = HashSet<Throwable>()
        var current: Throwable? = t
        while (current != null && seen.add(current)) {
            if (current is IOException) return true
            current = current.cause
        }
        return false
    }

    private fun label(service: TrackingService): String = when (service) {
        TrackingService.SIMKL -> "Simkl"
        TrackingService.MDBLIST -> "MDBList"
        TrackingService.MAL -> "MAL"
    }

    private fun label(serviceName: String?): String =
        when (serviceName?.trim()?.uppercase()) {
            TrackingService.SIMKL.name -> "Simkl"
            TrackingService.MDBLIST.name -> "MDBList"
            TrackingService.MAL.name -> "MAL"
            else -> "Dienst"
        }
}
