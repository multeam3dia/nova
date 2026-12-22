package de.nova.player.tracking

import de.nova.player.core.HttpError

/** Short, safe messages for reports and settings. Never include request data. */
object TrackingErrors {
    fun publicMessage(service: TrackingService, throwable: Throwable): String {
        val code = when (throwable) {
            is HttpError -> throwable.code.takeIf { it > 0 }
            is TrackingApiException -> throwable.status.takeIf { it > 0 }
            else -> null
        }
        val label = label(service)
        return if (code != null) "$label: HTTP $code" else "$label: Fehler"
    }

    fun publicMessage(serviceName: String?, stored: String?): String {
        val label = label(serviceName)
        if (stored.isNullOrBlank()) return "$label: Fehler"
        val text = stored.trim()
        val code = Regex("""\bHTTP\s+(\d{3})\b""").find(text)?.groupValues?.get(1)
        if (code != null) return "$label: HTTP $code"
        val detail = safeStoredDetail(text) ?: return "$label: Fehler"
        val withoutPrefix = listOf("Simkl", "MDBList", "MAL").firstOrNull {
            detail.startsWith("$it:", ignoreCase = true)
        }?.let { detail.substringAfter(':').trim() } ?: detail
        if (withoutPrefix.isBlank() || withoutPrefix.equals("Fehler", ignoreCase = true)) {
            return "$label: Fehler"
        }
        if (withoutPrefix.startsWith("$label ", ignoreCase = true)) return withoutPrefix
        return "$label: $withoutPrefix"
    }

    private fun safeStoredDetail(text: String): String? {
        if (text.length > 80) return null
        if (text.any { it == '\n' || it == '\r' || Character.isISOControl(it) }) return null
        if (text.any { it == '?' || it == '&' || it == '=' || it == '@' }) return null
        val unsafe = Regex(
            """(?i)(https?://|www\.|\b(?:apikey|access_token|refresh_token|client_id|client_secret|secret|token|bearer)\b)"""
        )
        if (unsafe.containsMatchIn(text)) return null
        return text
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
