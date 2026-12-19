package de.nova.player.skip

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.TitleDiagnose
import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.metadata.TitleMetadata
import java.util.Locale

/** One readable line for the diagnose log about the skip mappings and the skip source. */
object SkipDiagnose {

    data class Context(
        val title: String,
        val year: Int?,
        val kind: Kind,
        val source: SourceId,
        val season: Int?,
        val episode: Int,
        val absoluteEpisode: Int? = null,
        val durationMs: Long = 0L,
        val meta: TitleMetadata? = null,
        val mapped: MappedMalEpisode? = null,
        val tmdb: ServiceEpisode? = null,
        val tvdb: ServiceEpisode? = null
    )

    fun line(context: Context, result: SkipResult): String {
        val source = when {
            result.source != null && result.cached -> "${result.source} (Cache)"
            result.source != null -> result.source
            result.stamps.isEmpty() -> "keine"
            else -> "unbekannt"
        }
        val attempts = if (result.cached) {
            "nicht gefragt (Cache)"
        } else {
            result.attempts.joinToString("; ") { attempt ->
                when {
                    attempt.error != null -> "${attempt.provider}=Fehler (${attempt.error})"
                    else -> "${attempt.provider}=${attempt.count ?: 0}"
                }
            }.ifEmpty { "keine" }
        }
        val stamps = result.stamps.joinToString(", ") { stamp ->
            "${stamp.type.name} ${seconds(stamp.startMs)}–${seconds(stamp.endMs)}s"
        }.ifEmpty { "keine" }
        return prefix(context) +
            "; Versuche: $attempts; Zeiten: $source [$stamps]"
    }

    fun timeoutLine(context: Context): String =
        prefix(context) + "; Versuche: abgebrochen nach 20 s; Zeiten: Zeitüberschreitung"

    private fun prefix(context: Context): String {
        val mapping = context.mapped?.let { mapped ->
            "MAL ${mapped.malId}, Folge ${mapped.episode} " +
                "(S${mapped.season}/E${mapped.number}, absolut ${mapped.absoluteEpisode}, " +
                "Regel=${if (mapped.ruleApplied) "ja" else "nein"})"
        } ?: context.absoluteEpisode?.let { "keine MAL-Zuordnung, absolut $it" } ?: "keine"
        val introDb = episode(context.tmdb)
        val tvdb = episode(context.tvdb)
        val duration = seconds(context.durationMs)
        val meta = TitleDiagnose.metadataLine(
            context.meta,
            context.title,
            context.year,
            context.kind,
            context.source,
            context.season,
            context.episode
        )
        return "$meta; Dauer=${duration}s; Zuordnung: $mapping; " +
            "TheIntroDB: $introDb; IntroDB: $tvdb"
    }

    private fun episode(value: ServiceEpisode?): String =
        value?.let { "S${it.season}/E${it.episode}" } ?: "keine"

    private fun seconds(ms: Long): String =
        String.format(Locale.GERMANY, "%.1f", ms / 1000.0)
}
