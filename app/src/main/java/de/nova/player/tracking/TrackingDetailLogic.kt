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
}
