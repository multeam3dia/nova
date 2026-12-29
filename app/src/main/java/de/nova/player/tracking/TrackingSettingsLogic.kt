package de.nova.player.tracking

import de.nova.player.core.Kind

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
        val label = serviceLabel(report.service)
        "$label: ${report.imported} importiert, ${report.pushed} gesendet, ${report.failed} Fehler"
    }

    fun reportMessages(reports: List<ServiceReport>): List<String> =
        reportLines(reports) +
            reports.mapNotNull { report ->
                report.error?.takeIf { it.isNotBlank() }?.let { error ->
                    TrackingErrors.publicMessage(report.service, error)
                }
            } +
            reports.mapNotNull { report ->
                report.unassigned.takeIf { it > 0 }?.let { count ->
                    val label = serviceLabel(report.service)
                    val entries = if (count == 1) "Eintrag" else "Einträge"
                    "Info: $count $label-$entries nicht zugeordnet. " +
                        "Meist sind das Titel, die nur bei $label gespeichert sind. " +
                        "Das ist kein Fehler."
                }
            }

    /** One line per title and service that still needs a manual binding. */
    fun missingBindingLines(rows: List<TrackingOutboxRow>): List<String> =
        rows.filter {
            it.state == OutboxState.NEEDS_BINDING || it.lastError == "Zuordnung fehlt"
        }
            .groupBy { it.service to it.intent.titleKey }
            .values
            .sortedWith(
                compareBy(
                    { serviceLabel(it.first().service) },
                    { it.first().intent.title }
                )
            )
            .map { sameTitle ->
                val first = sameTitle.first()
                val title = first.intent.title.trim().ifBlank { "Ohne Titel" }
                val episodes = sameTitle
                    .mapNotNull { episodeLabel(it.intent) }
                    .distinct()
                val suffix = if (episodes.isNotEmpty()) {
                    " (${episodes.joinToString(", ")})"
                } else {
                    ""
                }
                "${serviceLabel(first.service)}: „$title“$suffix – " +
                    "Titel öffnen, „Zuordnen“ wählen, dann abgleichen."
            }

    private fun episodeLabel(intent: TrackingIntent): String? = when {
        intent.kind == Kind.MOVIE -> "Film"
        intent.season > 0 && intent.number > 0 -> "Staffel ${intent.season}, Folge ${intent.number}"
        intent.number > 0 -> "Folge ${intent.number}"
        else -> null
    }

    private fun serviceLabel(raw: String): String {
        val service = TrackingService.entries.firstOrNull {
            it.name == raw.trim().uppercase()
        }
        return when (service) {
            TrackingService.SIMKL -> "Simkl"
            TrackingService.MDBLIST -> "MDBList"
            TrackingService.MAL -> "MAL"
            null -> raw.trim().ifBlank { "Dienst" }
        }
    }

    private fun serviceLabel(service: TrackingService): String = when (service) {
        TrackingService.SIMKL -> "Simkl"
        TrackingService.MDBLIST -> "MDBList"
        TrackingService.MAL -> "MAL"
    }
}
