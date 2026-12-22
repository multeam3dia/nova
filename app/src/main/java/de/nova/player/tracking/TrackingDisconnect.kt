package de.nova.player.tracking

import de.nova.player.work.TrackingWorkDecision

class TrackingDisconnect(
    private val clearTokens: suspend (String, TrackingService) -> Unit,
    private val clearKey: suspend (String) -> Unit,
    private val clearService: suspend (String, TrackingService) -> Unit,
    private val config: suspend () -> TrackingConfig,
    private val decision: (TrackingConfig) -> TrackingWorkDecision,
    private val applyScheduler: suspend (TrackingWorkDecision) -> Unit
) {
    suspend fun run(profile: String, service: TrackingService): TrackingWorkDecision {
        clearTokens(profile, service)
        if (service == TrackingService.MDBLIST) clearKey(profile)
        clearService(profile, service)
        val result = decision(config())
        applyScheduler(result)
        return result
    }
}
