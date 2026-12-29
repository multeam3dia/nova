package de.nova.player.tracking

import de.nova.player.core.Kind

object TrackingDetailLogic {

    fun services(plan: TrackingPlan, kind: Kind): Set<TrackingService> {
        if (!plan.active) return emptySet()
        val scope = if (kind == Kind.ANIME) MediaScope.ANIME else MediaScope.VIDEO
        return plan.targets(scope)
    }

    fun label(
        service: TrackingService,
        watched: Int,
        total: Int?,
        bound: Boolean
    ): String {
        if (!bound) return "Nicht zugeordnet"
        val name = when (service) {
            TrackingService.SIMKL -> "Simkl"
            TrackingService.MDBLIST -> "MDBList"
            TrackingService.MAL -> "MAL"
        }
        return if (total == null) "$name: $watched" else "$name: $watched/$total"
    }

    fun bound(service: TrackingService, titleKey: String, bindings: List<TrackingBinding>): Boolean =
        bindings.any { it.service == service && it.titleKey == titleKey }

    /** Bound services always show their state; unbound ones only when asked. */
    fun visible(
        service: TrackingService,
        titleKey: String,
        bindings: List<TrackingBinding>,
        showUnbound: Boolean
    ): Boolean = showUnbound || bound(service, titleKey, bindings)

    data class BindingSyncNote(val text: String, val failed: Boolean)

    /** Short note after a manual assignment: did the automatic sync clear the open row? */
    fun bindingSyncNote(state: BindingSyncState): BindingSyncNote? {
        if (state.running) return BindingSyncNote("Abgleich läuft …", failed = false)
        val report = state.report
        val serviceReport = report?.services?.firstOrNull {
            it.service == state.service.name
        }
        val failure = state.error
            ?.let { TrackingErrors.publicMessage(state.service.name, it) }
            ?: serviceReport?.takeIf { !it.ok }?.error
                ?.let { TrackingErrors.publicMessage(state.service.name, it) }
            ?: (if (report == null) "Abgleich nicht verfügbar" else null)
            ?: (if (serviceReport == null) "Dienst ist nicht im Abgleich" else null)
        if (failure != null) {
            val reason = failure.trim().ifBlank { "Dienst meldet einen Fehler" }
            return BindingSyncNote("Abgleich fehlgeschlagen: $reason", failed = true)
        }
        val before = state.openBefore
        val after = state.openAfter ?: before
        return when {
            before == 0 -> BindingSyncNote(
                "Abgleich erledigt: Keine offene Meldung für diesen Titel.", failed = false
            )
            after == 0 -> BindingSyncNote(
                "Abgleich erledigt: Die offene Meldung ist weg.", failed = false
            )
            after < before -> {
                val done = before - after
                val verb = if (done == 1) "ist" else "sind"
                BindingSyncNote(
                    "Abgleich erledigt: $done von $before offenen Meldungen $verb weg.",
                    failed = false
                )
            }
            else -> BindingSyncNote(
                "Abgleich fertig: Die offene Meldung bleibt.", failed = false
            )
        }
    }
}
