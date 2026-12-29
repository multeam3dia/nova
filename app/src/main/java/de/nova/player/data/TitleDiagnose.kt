package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TitleMetadata
import de.nova.player.player.PlaybackStartTiming
import java.util.Locale

/** Readable title, origin and ID text for the diagnose log. */
object TitleDiagnose {

    fun quoted(text: String): String = "\"" + text.replace("\"", "'") + "\""

    /**
     * Source names, IDs, hosts and known source addresses that can appear in
     * logs, traces and reports. Visible output uses only the neutral labels.
     */
    private val neutralSources: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\baniworld\.(?:to|cc|io|domains)\b""") to "Animequelle",
        Regex("""(?i)\banicloud\.(?:io|to)\b""") to "Animequelle",
        Regex("""(?i)\bserienstream\.(?:to|cx)\b""") to "Serienquelle",
        Regex("""(?i)\bserien\.domains\b""") to "Serienquelle",
        Regex("""(?i)\bs\.to\b""") to "Serienquelle",
        Regex("""(?i)\bfilmo\.(?:to|domains)\b""") to "Filmquelle 1",
        Regex("""(?i)\bhd-?filme\.(?:to|today|stream)\b""") to "Filmquelle 2",
        Regex("""\b186\.2\.175\.111\b""") to "Animequelle",
        Regex("""\b186\.2\.175\.5\b""") to "Serienquelle",
        Regex("""\b45\.10\.243\.23\b""") to "Filmquelle 1",
        Regex("""\b(?:AniWorld|Aniworld|ANIWORLD)(?=[A-Z]|\b)""") to "Animequelle",
        Regex("""\b(?:Anicloud|AniCloud|ANICLOUD)(?=[A-Z]|\b)""") to "Animequelle",
        Regex("""\b(?:Serienstream|SerienStream|SERIENSTREAM)(?=[A-Z]|\b)""") to "Serienquelle",
        Regex("""\b(?:HdFilme|HDFilme|Hdfilme|HD_FILME)(?=[A-Z]|\b)""") to "Filmquelle 2",
        Regex("""\b(?:Filmo|FILMO)(?=[A-Z]|\b)""") to "Filmquelle 1",
        Regex("""(?i)\baniworld\b""") to "Animequelle",
        Regex("""(?i)\banicloud\b""") to "Animequelle",
        Regex("""(?i)\bserienstream\b""") to "Serienquelle",
        Regex("""(?i)\bhd-?filme\b""") to "Filmquelle 2",
        Regex("""(?i)\bfilmo\b""") to "Filmquelle 1"
    )

    fun neutralizeSources(text: String): String {
        var out = text
        for ((pattern, label) in neutralSources) out = pattern.replace(out, label)
        return out
    }

    fun animeOrigin(kind: Kind, source: SourceId): String = when {
        kind != Kind.ANIME -> "nicht zutreffend"
        source == SourceId.SERIENSTREAM ->
            "${source.neutralLabel} (Serien-Migration: aus Serien-Katalog als Anime übernommen)"
        source == SourceId.ANIWORLD ->
            "${source.neutralLabel} (Anime-Katalog, keine Serien-Migration)"
        else -> "${source.neutralLabel} (keine Serien-Migration)"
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
            "Quelle=${source.neutralLabel}, $episodePart"
    }

    /** Short page name for lists. Links stay out of the log. */
    fun slug(url: String): String = url.substringAfterLast('/').substringBefore('?').ifBlank { "-" }

    fun card(card: Card): String =
        "${quoted(card.title)} [${card.kind.name}/${card.source.neutralLabel}] ${slug(card.url)}"

    /** Up to [max] search or catalog results in one line. */
    fun cardList(cards: List<Card>, max: Int = 20): String {
        if (cards.isEmpty()) return "keine"
        val head = cards.take(max).joinToString("; ") { card(it) }
        return if (cards.size > max) "$head; … und ${cards.size - max} weitere" else head
    }

    fun detailsLine(
        d: Details,
        kind: Kind,
        source: SourceId,
        cached: Boolean,
        meta: TitleMetadata? = null
    ): String {
        val sourceImdb = d.imdbId?.takeIf { it.isNotBlank() } ?: "keine"
        val metaText = if (meta == null) {
            "fehlt"
        } else {
            "Status=${meta.status.name}, Herkunft=${meta.origin.name}, " +
                "Notiz=${meta.note ?: "-"}, IDs: ${ids(meta.ids)}"
        }
        return "Titel=${quoted(d.title)}, Art=${kind.name}, Quelle=${source.neutralLabel}, " +
            "Jahr=${d.year ?: "-"}, Quell-IMDb=$sourceImdb, " +
            "Staffeln=[${d.seasons.mapNotNull { it.number }.joinToString(",")}], " +
            "Anime-Herkunft: ${animeOrigin(kind, source)}, " +
            "Metadaten: $metaText, Cache=${if (cached) "ja" else "nein"}"
    }

    fun episodesLine(
        d: Details,
        kind: Kind,
        source: SourceId,
        season: Season,
        list: List<Episode>,
        cached: Boolean,
        meta: TitleMetadata? = null
    ): String {
        val sourceImdb = d.imdbId?.takeIf { it.isNotBlank() } ?: "keine"
        val range = if (list.isEmpty()) "" else {
            ", Erste=${list.minOf { it.number }}, Letzte=${list.maxOf { it.number }}"
        }
        return "Titel=${quoted(d.title)}, Art=${kind.name}, Quelle=${source.neutralLabel}, " +
            "Quell-IMDb=$sourceImdb, Metadaten-IDs: ${ids(meta?.ids)}, " +
            "Staffel=${season.label}, Folgen=${list.size}$range, " +
            "Cache=${if (cached) "ja" else "nein"}"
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

    /** Hoster entries of a page with their track labels, for the log. */
    fun hostersText(hosters: List<Hoster>): String =
        hosters.joinToString("; ") { "${it.name} (${it.trackLabel.ifBlank { "-" }})" }
            .ifEmpty { "keine" }

    /** Preferred hoster, page list and the order in which the hosters are tried. */
    fun hosterChoiceLine(
        hosters: List<Hoster>,
        order: List<Hoster>,
        preferred: String,
        track: String,
        fallback: Boolean,
        fastHoster: String = ""
    ): String = "Anbieterwahl: bevorzugt=$preferred, Spur=${quoted(track)}, " +
        "Fallback=${if (fallback) "ja" else "nein"}, " +
        "Seite=[${hostersText(hosters)}], " +
        "Reihenfolge=[${order.joinToString(", ") { it.name }.ifEmpty { "keine" }}]" +
        if (fastHoster.isBlank()) "" else ", schnell=$fastHoster"

    /** Chosen hoster and the failed attempts before it. */
    fun hosterReadyLine(
        hoster: String,
        hosterTrack: String,
        preferred: String,
        track: String,
        fallback: Boolean,
        failures: List<String>
    ): String = "Anbieter bereit: Hoster=$hoster (${hosterTrack.ifBlank { "-" }}), " +
        "Spur=${quoted(track)}, bevorzugt=$preferred, " +
        "Fallback=${if (fallback) "ja" else "nein"}, " +
        "Fehlversuche=${failures.joinToString("; ").ifEmpty { "keine" }}"

    /** Time to the first picture and what happened to the remembered provider. */
    fun firstPictureLine(
        hoster: String,
        timing: PlaybackStartTiming,
        remembered: Boolean,
        forgotten: Boolean = false
    ): String = "Erstes Bild: Hoster=${hoster.ifBlank { "unbekannt" }}, " +
        "Zeit=${timing.toFirstPictureMs} ms, Puffer=${timing.bufferedMs} ms, " +
        "gemerkt=" + when {
            remembered -> "ja"
            forgotten -> "entfernt"
            else -> "nein"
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

/**
 * Remembers what one visit of the detail screen already wrote to the log.
 * The screen can leave and re-enter the composition on the way to the player
 * and back, without writing details or the same season a second time.
 */
class DetailLogGate(
    detailsUrl: String? = null,
    seasonUrls: List<String> = emptyList()
) {
    var detailsUrl: String? = detailsUrl
        private set
    private val seasonUrls = seasonUrls.toMutableSet()

    fun savedSeasons(): List<String> = seasonUrls.toList()

    /** True only the first time this visit sees [url]. */
    fun takeDetails(url: String): Boolean {
        if (detailsUrl == url) return false
        detailsUrl = url
        return true
    }

    /** True only the first time this visit reads the episodes of [seasonUrl]. */
    fun takeEpisodes(seasonUrl: String): Boolean = seasonUrls.add(seasonUrl)
}
