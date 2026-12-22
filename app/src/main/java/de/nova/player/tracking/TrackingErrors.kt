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
        val code = Regex("""\bHTTP\s+(\d{3})\b""").find(stored)?.groupValues?.get(1)
        return if (code != null) "$label: HTTP $code" else "$label: Fehler"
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
