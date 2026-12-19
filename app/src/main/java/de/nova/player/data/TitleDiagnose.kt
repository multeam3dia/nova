package de.nova.player.data

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TitleMetadata
import java.util.Locale

/** Readable title, origin and ID text for the diagnose log. */
object TitleDiagnose {

    fun quoted(text: String): String = "\"" + text.replace("\"", "'") + "\""

    fun animeOrigin(kind: Kind, source: SourceId): String = when {
        kind != Kind.ANIME -> "nicht zutreffend"
        source == SourceId.SERIENSTREAM ->
            "Serienstream (Serien-Migration: aus Serien-Katalog als Anime übernommen)"
        source == SourceId.ANIWORLD -> "AniWorld (Anime-Katalog, keine Serien-Migration)"
        else -> "${source.name} (keine Serien-Migration)"
    }

    fun titlePart(
        title: String,
        year: Int?,
        kind: Kind,
        source: SourceId,
        season: Int?,
        episode: Int
    ): String {
        val yearPart = year?.let { " ($it)" } ?: ""
        val episodePart = when {
            kind == Kind.MOVIE -> "Film"
            season != null -> "S$season/E$episode"
            else -> "E$episode"
        }
        return "Titel=${quoted(title)}$yearPart, Art=${kind.name}, " +
            "Quelle=${source.name}, $episodePart"
    }

    fun ids(ids: ExternalIds?): String {
        if (ids == null) return "keine"
        val list = listOfNotNull(
            ids.imdb?.let { "IMDb=$it" },
            ids.tmdb?.let { "TMDB=$it" },
            ids.tvdb?.let { "TVDB=$it" },
            ids.mal?.let { "MAL=$it" },
            ids.trakt?.let { "Trakt=$it" },
            ids.mdblist?.let { "MDBList=$it" }
        )
        return list.joinToString(", ").ifEmpty { "keine" }
    }

    fun metadataLine(
        meta: TitleMetadata?,
        title: String,
        year: Int?,
        kind: Kind,
        source: SourceId,
        season: Int?,
        episode: Int
    ): String {
        val shownTitle = meta?.title?.takeIf { it.isNotBlank() } ?: title
        val shownYear = meta?.year ?: year
        val extra = ArrayList<String>()
        meta?.band?.let { extra.add("Band=${it.name}") }
        meta?.margin?.let { extra.add("Margin=${String.format(Locale.US, "%.3f", it)}") }
        meta?.sourceImdb?.takeIf { it.isNotBlank() }?.let { extra.add("Quell-IMDb=$it") }
        if (!meta?.evidence.isNullOrEmpty()) {
            extra.add("Belege=${meta?.evidence?.joinToString("+")}")
        }
        meta?.collisionIds?.let { extra.add("Kollision=${ids(it)}") }
        val metaText = "Status=${meta?.status?.name ?: "fehlt"}, " +
            "Herkunft=${meta?.origin?.name ?: "fehlt"}, Notiz=${meta?.note ?: "-"}" +
            if (extra.isEmpty()) "" else ", " + extra.joinToString(", ")
        return titlePart(shownTitle, shownYear, kind, source, season, episode) +
            "; IDs: ${ids(meta?.ids)}; Metadaten: $metaText; " +
            "Anime-Herkunft: ${animeOrigin(kind, source)}"
    }

    fun playerLine(
        title: String,
        year: Int?,
        kind: Kind,
        source: SourceId,
        season: Int?,
        episode: Int,
        hoster: String,
        track: String,
        fallback: Boolean,
        failures: List<String>,
        meta: TitleMetadata? = null
    ): String = metadataLine(meta, title, year, kind, source, season, episode) +
        "; Hoster=${hoster.ifBlank { "unbekannt" }}, Spur=${quoted(track.ifBlank { "Standard" })}, " +
        "Fallback=${if (fallback) "ja" else "nein"}" +
        "; Fehlversuche=${failures.joinToString("; ").ifEmpty { "keine" }}"
}
