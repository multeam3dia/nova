package de.nova.player.tracking

internal fun parseTrackingImportService(raw: String): TrackingService? =
    raw.trim().takeIf { it == TrackingService.SIMKL.name || it == TrackingService.MDBLIST.name }
        ?.let { TrackingService.valueOf(it) }

internal fun parseTrackingAnimeMode(raw: String): AnimeTrackingMode =
    AnimeTrackingMode.entries.firstOrNull { it.name == raw.trim() } ?: AnimeTrackingMode.SIMKL_MDBLIST

internal fun parseTrackingParallelTargets(raw: String): Set<TrackingService> =
    raw.split(",")
        .map { it.trim() }
        .filter { name -> TrackingService.entries.any { it.name == name } }
        .map { TrackingService.valueOf(it) }
        .toSet()

internal fun normalizeTrackingImportService(raw: String): String =
    parseTrackingImportService(raw)?.name.orEmpty()

internal fun normalizeTrackingAnimeMode(raw: String): String =
    parseTrackingAnimeMode(raw).name

internal fun normalizeTrackingParallelTargets(raw: String): String =
    TrackingService.entries.filter { it in parseTrackingParallelTargets(raw) }.joinToString(",") { it.name }

object TrackingSelection {
    fun plan(config: TrackingConfig): TrackingPlan {
        if (!config.enabled) return TrackingPlan()

        val videoChoices = config.connected.filter {
            it == TrackingService.SIMKL || it == TrackingService.MDBLIST
        }.toSet()
        val videoImport = config.importService?.takeIf { it in videoChoices }
            ?: videoChoices.singleOrNull()
        val animeImport = if (config.animeMode == AnimeTrackingMode.MAL) {
            TrackingService.MAL.takeIf { it in config.connected }
        } else {
            videoImport
        }

        if (videoImport == null && animeImport == null) return TrackingPlan()

        fun targets(scope: MediaScope, base: TrackingService?): Set<TrackingService> {
            if (base == null) return emptySet()
            val result = linkedSetOf(base)
            if (config.parallelEnabled) {
                config.parallelTargets
                    .filter { it in config.connected && (scope != MediaScope.VIDEO || it != TrackingService.MAL) }
                    .forEach { result += it }
            }
            return result
        }

        return TrackingPlan(
            active = true,
            importSource = mapOf(
                MediaScope.VIDEO to videoImport,
                MediaScope.ANIME to animeImport
            ),
            pushTargets = mapOf(
                MediaScope.VIDEO to targets(MediaScope.VIDEO, videoImport),
                MediaScope.ANIME to targets(MediaScope.ANIME, animeImport)
            )
        )
    }
}
