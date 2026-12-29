package de.nova.player.tracking

import de.nova.player.core.Kind
import de.nova.player.core.SourceId

data class MissingBindingTitle(
    val service: TrackingService,
    val titleKey: String,
    val title: String,
    val kind: Kind,
    val source: SourceId,
    val episodes: List<String>,
    val line: String
)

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

    /** One entry per title and service that still needs a manual binding. */
    fun missingBindingTitles(rows: List<TrackingOutboxRow>): List<MissingBindingTitle> =
        rows.filter {
            it.state == OutboxState.NEEDS_BINDING || it.lastError == "Zuordnung fehlt"
        }
            .groupBy { it.service to it.intent.titleKey }
            .values
            .map { sameTitle ->
                val first = sameTitle.first()
                val title = first.intent.title.trim().ifBlank { "Ohne Titel" }
                val episodes = sameTitle
                    .mapNotNull { episodeLabel(it.intent) }
                    .distinct()
                MissingBindingTitle(
                    service = first.service,
                    titleKey = first.intent.titleKey,
                    title = title,
                    kind = first.intent.kind,
                    source = first.intent.source,
                    episodes = episodes,
                    line = missingBindingLine(first.service, title, episodes)
                )
            }
            .sortedWith(
                compareBy(
                    { serviceLabel(it.service) },
                    { it.title }
                )
            )

    fun missingBindingLines(rows: List<TrackingOutboxRow>): List<String> =
        missingBindingTitles(rows).map { it.line }

    private fun missingBindingLine(
        service: TrackingService,
        title: String,
        episodes: List<String>
    ): String {
        val suffix = if (episodes.isNotEmpty()) {
            " (${episodes.joinToString(", ")})"
        } else {
            ""
        }
        return "${serviceLabel(service)}: „$title“$suffix – " +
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
