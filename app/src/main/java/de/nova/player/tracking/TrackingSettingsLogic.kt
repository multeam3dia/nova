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

    fun syncBlockedMessage(config: TrackingConfig, plan: TrackingPlan): String? {
        if (!config.enabled || plan.active) return null
        val choices = importServices(config.connected)
        return if (choices.size > 1 && config.importService !in choices) {
            "Bitte eine Importquelle wählen."
        } else {
            "Kein Dienst verbunden."
        }
    }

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
        val unassigned = if (report.unassigned > 0) ", ${report.unassigned} nicht zugeordnet" else ""
        "$label: ${report.imported} importiert, ${report.pushed} gesendet, ${report.failed} Fehler$unassigned"
    }

    fun reportMessages(reports: List<ServiceReport>): List<String> =
        reportLines(reports) + reports.mapNotNull { report ->
            report.error?.takeIf { it.isNotBlank() }?.let { error ->
                TrackingErrors.publicMessage(report.service, error)
            }
        }
}
