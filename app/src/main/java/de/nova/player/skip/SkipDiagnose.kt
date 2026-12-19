package de.nova.player.skip

import de.nova.player.metadata.MappedMalEpisode

/** One readable line for the diagnose log about the MAL lookup and the skip source. */
object SkipDiagnose {
    fun line(resolvedMalId: Int?, mapped: MappedMalEpisode?, result: SkipResult): String {
        val source = when {
            result.source != null && result.cached -> "${result.source} (Cache)"
            result.source != null -> result.source
            result.stamps.isEmpty() -> "keine"
            else -> "unbekannt"
        }
        return prefix(resolvedMalId, mapped) + "Zeiten: $source"
    }

    fun timeoutLine(resolvedMalId: Int?, mapped: MappedMalEpisode?): String =
        prefix(resolvedMalId, mapped) + "Zeiten: Zeitüberschreitung"

    private fun prefix(resolvedMalId: Int?, mapped: MappedMalEpisode?): String {
        val resolved = resolvedMalId?.toString() ?: "fehlt"
        val mapping = if (mapped == null) {
            "keine"
        } else {
            "MAL ${mapped.malId}, Folge ${mapped.episode} " +
                "(S${mapped.season}/E${mapped.number}, absolut ${mapped.absoluteEpisode})"
        }
        return "MAL-ID aufgelöst: $resolved; Zuordnung: $mapping; "
    }
}
