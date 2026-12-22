package de.nova.player.tracking

import de.nova.player.core.HttpError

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
        if (!safeDetail.matches(text) || secretWord.containsMatchIn(text)) return "$label: Fehler"
        val detail = serviceLabels
            .firstOrNull { text.startsWith("$it:", ignoreCase = true) }
            ?.let { text.substringAfter(':').trim() }
            ?: text
        if (detail.isBlank() || detail.equals("Fehler", ignoreCase = true)) return "$label: Fehler"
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
        return if (code != null) "$label: HTTP $code" else "$label: Fehler"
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
