package de.nova.player.skip

import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.ServiceEpisode

/** One readable line for the diagnose log about the skip mappings and the skip source. */
object SkipDiagnose {
    fun line(
        resolvedMalId: Int?,
        mapped: MappedMalEpisode?,
        tmdb: ServiceEpisode?,
        tvdb: ServiceEpisode?,
        result: SkipResult
    ): String {
        val source = when {
            result.source != null && result.cached -> "${result.source} (Cache)"
            result.source != null -> result.source
            result.stamps.isEmpty() -> "keine"
            else -> "unbekannt"
        }
        return prefix(resolvedMalId, mapped, tmdb, tvdb) + "Zeiten: $source"
    }

    fun timeoutLine(
        resolvedMalId: Int?,
        mapped: MappedMalEpisode?,
        tmdb: ServiceEpisode?,
        tvdb: ServiceEpisode?
    ): String = prefix(resolvedMalId, mapped, tmdb, tvdb) + "Zeiten: Zeitüberschreitung"

    private fun prefix(
        resolvedMalId: Int?,
        mapped: MappedMalEpisode?,
        tmdb: ServiceEpisode?,
        tvdb: ServiceEpisode?
    ): String {
        val resolved = resolvedMalId?.toString() ?: "fehlt"
        val mapping = if (mapped == null) {
            "keine"
        } else {
            "MAL ${mapped.malId}, Folge ${mapped.episode} " +
                "(S${mapped.season}/E${mapped.number}, absolut ${mapped.absoluteEpisode})"
        }
        return "MAL-ID aufgelöst: $resolved; Zuordnung: $mapping; " +
            "TheIntroDB: ${episode(tmdb)}; IntroDB: ${episode(tvdb)}; "
    }

    private fun episode(value: ServiceEpisode?): String =
        value?.let { "S${it.season}/E${it.episode}" } ?: "keine"
}
