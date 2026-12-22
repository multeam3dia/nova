package de.nova.player.tracking

object TrackingSettingsLogic {
    fun accountStatus(
        service: TrackingService,
        connected: Boolean,
        configured: Boolean
    ): String = when {
        connected -> "Verbunden"
        configured || service == TrackingService.MDBLIST -> "Nicht verbunden"
        else -> "Client-ID fehlt"
    }

    fun importServices(connected: Set<TrackingService>): List<TrackingService> =
        listOf(TrackingService.SIMKL, TrackingService.MDBLIST).filter { it in connected }

    fun connectEnabled(hasDeviceCode: Boolean, starting: Boolean): Boolean =
        !hasDeviceCode && !starting

    fun reportLines(reports: List<ServiceReport>): List<String> = reports.map { report ->
        val service = TrackingService.entries.firstOrNull {
            it.name == report.service.trim().uppercase()
        }
        val label = when (service) {
            TrackingService.SIMKL -> "Simkl"
            TrackingService.MDBLIST -> "MDBList"
            TrackingService.MAL -> "MAL"
            null -> report.service.trim().ifBlank { "Dienst" }
        }
        "$label: ${report.imported} importiert, ${report.pushed} gesendet, ${report.failed} Fehler"
    }
}
