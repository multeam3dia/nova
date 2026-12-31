package de.nova.player.metadata

import de.nova.player.core.Kind
import de.nova.player.data.TitleText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object MetadataMatcher {

    private val IMDB = Regex("""tt\d{5,}""")
    private val YEAR = Regex("""(?:19|20)\d{2}""")
    private val COLON = Regex("""\s*[:：]\s*""")
    private val DASH = Regex("""\s+[-–—]\s+""")
    private val FORMAT_FREE = Regex(
        """(?i)\s*(?:[:\-–—]\s*)?(?:sd\s+theatre|short\s+animation\s+series|short\s+animation|special\s+episode|special|ova)\s*$"""
    )
    private val FORMAT_SUFFIX = Regex(
        """(?i)(?:\s*[-:–—]\s*|\s+)(shorts?|ova|specials?|movie|film|sd\s+theatre|short\s+animation\s+series|short\s+animation|special\s+episode)$"""
    )

    /** Uses the first year, so ranges like "1990 - 1998" or "1990 bis 1998" start at 1990. */
    fun parseYear(text: String?): Int? = text?.let { YEAR.find(it)?.value?.toIntOrNull() }

    fun isValidImdb(id: String?): Boolean = id != null && IMDB.matches(id)

    /**
     * Finds one IMDb ID in a title search result. A hit counts only with a very
     * similar title, a fitting year and a matching media type. Two different
     * IDs stay unused.
     */
    fun matchingImdbId(
        title: String,
        year: Int?,
        kind: Kind,
        candidates: List<MetadataCandidate>
    ): String? {
        val allowed = when (kind) {
            Kind.MOVIE -> setOf(MediaType.MOVIE)
            Kind.SERIES -> setOf(MediaType.SHOW)
            Kind.ANIME -> setOf(MediaType.MOVIE, MediaType.SHOW)
        }
        val found = candidates.filter { candidate ->
            val score = similarity(title, candidate.title)
            val yearOk = if (year == null) {
                score >= 0.999
            } else {
                candidate.year != null && abs(year - candidate.year) <= 1
            }
            isValidImdb(candidate.ids.imdb) && candidate.type in allowed && score >= 0.94 && yearOk
        }.mapNotNull { it.ids.imdb }.distinct()
        return found.singleOrNull()
    }

    /** Removes a trailing release year in parentheses, as AniWorld often puts it in the title. */
    fun cleanTitle(title: String): String = TitleText.cleanTitle(title)

    /** Bounded search variants: full title, without year, without format suffix, without subtitle. */
    fun searchQueries(title: String): List<String> {
        val raw = title.trim()
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        fun add(value: String?, derived: Boolean = true) {
            val text = value?.trim().orEmpty()
            if (text.isEmpty()) return
            val key = TitleText.key(text)
            if (key.isEmpty()) return
            // Derived queries like "Re" or "Persona 3: The" only add noise.
            if (derived && (key.length < 3 || TitleText.words(text).lastOrNull() in TRAILING_NOISE)) return
            if (!seen.add(key)) return
            out.add(text)
        }
        val cleaned = cleanTitle(raw)
        add(raw, derived = false)
        add(cleaned)
        add(FORMAT_FREE.replace(cleaned, "").trim())
        if (DASH.containsMatchIn(cleaned)) add(DASH.split(cleaned, limit = 2).firstOrNull())
        if (COLON.containsMatchIn(cleaned)) add(COLON.split(cleaned, limit = 2).firstOrNull())
        return out
    }

    /** Main title before a spaced dash subtitle, for example "Kokuho - Meister des Kabuki". */
    fun baseTitle(title: String): String? {
        val cleaned = cleanTitle(title)
        if (!DASH.containsMatchIn(cleaned)) return null
        val base = DASH.split(cleaned, limit = 2).firstOrNull()?.trim().orEmpty()
        return base.takeIf { TitleText.key(it).length >= 3 }
    }

    internal fun titleKey(title: String): String = TitleText.key(title)

    fun similarity(a: String, b: String): Double {
        val x = TitleText.key(cleanTitle(a))
        val y = TitleText.key(cleanTitle(b))
        if (x == y) return 1.0
        if (x.length < 2 || y.length < 2) return 0.0
        val left = bigrams(x)
        val right = bigrams(y)
        var common = 0
        for ((gram, count) in left) {
            common += min(count, right[gram] ?: 0)
        }
        return 2.0 * common / (x.length - 1 + y.length - 1)
    }

    private fun candidateTitles(candidate: MetadataCandidate): List<String> =
        (listOf(candidate.title) + candidate.alternativeTitles)
            .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { TitleText.key(it) }

    private fun titleSimilarityTo(queryTitle: String, candidate: MetadataCandidate): Double =
        candidateTitles(candidate).maxOfOrNull { similarity(queryTitle, it) } ?: 0.0

    private fun bigrams(text: String): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (i in 0 until text.length - 1) {
            val gram = text.substring(i, i + 2)
            out[gram] = (out[gram] ?: 0) + 1
        }
        return out
    }

    private fun formatSuffix(title: String): String? {
        val cleaned = cleanTitle(title)
        val match = FORMAT_SUFFIX.find(cleaned) ?: return null
        return when (val raw = match.groupValues[1].lowercase(Locale.ROOT)) {
            "shorts", "short" -> "short"
            "specials", "special" -> "special"
            "film", "movie" -> "movie"
            else -> raw
        }
    }

    private fun formatSuffixMismatch(a: String, b: String): Boolean =
        formatSuffix(a) != formatSuffix(b)

    fun coverage(score: Double, margin: Double, titleScore: Double, nearYear: Boolean): CoverageDecision {
        if (score >= 0.94 && margin >= 0.08) return CoverageDecision(ConfidenceBand.HIGH, true)
        if (score >= 0.82 && margin >= 0.04 && titleScore >= 0.78) {
            return CoverageDecision(ConfidenceBand.MEDIUM, true)
        }
        if (score >= 0.72 && margin >= 0.02 && nearYear && titleScore >= 0.78) {
            return CoverageDecision(ConfidenceBand.LOW, true)
        }
        return CoverageDecision(if (score < 0.82) ConfidenceBand.LOW else ConfidenceBand.MEDIUM, false)
    }

    fun decide(
        query: MetadataQuery,
        candidates: List<MetadataCandidate>,
        episodeCount: Int? = null
    ): MatchResult {
        val sourceImdb = query.sourceImdb?.takeIf { isValidImdb(it) }
        val sourceTmdb = query.sourceTmdb
        val allowed = when (query.kind) {
            Kind.MOVIE -> setOf(MediaType.MOVIE)
            Kind.SERIES -> setOf(MediaType.SHOW)
            Kind.ANIME -> setOf(MediaType.MOVIE, MediaType.SHOW)
        }
        val valid = candidates
            .filter { hasIdentityId(it.ids) && it.type in allowed }
            .distinctBy { identityKey(it.ids) }
        val sourceIds = if (sourceTmdb != null) {
            ExternalIds(imdb = sourceImdb, tmdb = sourceTmdb)
        } else {
            sourceImdb?.let { id ->
                candidates.firstOrNull { it.ids.imdb == id }?.ids ?: ExternalIds(imdb = id)
            }
        }
        val filtered = if (query.kind == Kind.ANIME && episodeCount != null && episodeCount > 1) {
            valid.filter { it.type != MediaType.MOVIE }
        } else valid
        if (sourceTmdb != null) {
            val sameTmdb = filtered.firstOrNull { it.ids.tmdb == sourceTmdb }
            if (sameTmdb != null) {
                return MatchResult(
                    MetadataStatus.CONFIRMED, sameTmdb.ids, sameTmdb,
                    evidence = listOf("source_tmdb"), assign = true
                )
            }
        }
        if (filtered.isEmpty()) {
            val note = if (query.kind == Kind.ANIME && episodeCount != null && episodeCount > 1 &&
                valid.isNotEmpty() && valid.all { it.type == MediaType.MOVIE }
            ) "movie_for_multi_episode" else "no_match"
            return early(sourceImdb, sourceIds, note)
        }

        val queryTitle = cleanTitle(query.title)
        val baseQueryTitle = baseTitle(queryTitle)
        val queryKey = titleKey(queryTitle)
        val queryWordCount = queryTitle.split(Regex("""\s+""")).count { it.isNotBlank() }
        val scored = filtered.map { candidate ->
            val rawTitleScore = titleSimilarityTo(queryTitle, candidate)
            val baseTitleScore = baseQueryTitle?.let { base ->
                candidateTitles(candidate).maxOfOrNull { similarity(base, it) } ?: 0.0
            } ?: 0.0
            val formatMismatch = formatSuffixMismatch(queryTitle, candidate.title)
            val candidateBaseExact = !formatMismatch &&
                queryWordCount >= 2 && queryKey.length >= 6 &&
                query.year != null && candidate.year == query.year &&
                episodeCount != null && candidate.episodeCount == episodeCount &&
                candidateTitles(candidate).any { title ->
                    val cleaned = cleanTitle(title)
                    listOf(COLON, DASH).any { separator ->
                        separator.containsMatchIn(cleaned) &&
                            titleKey(separator.split(cleaned, limit = 2).first()) == queryKey
                    }
                }
            val yearBonus = yearBonus(query.year, candidate.year)
            val nearYear = query.year != null && candidate.year != null && abs(query.year - candidate.year) <= 2
            var structureMatch = false
            var structureMismatch = false
            var structureBonus = 0.0
            if (episodeCount != null && candidate.episodeCount != null) {
                val a = episodeCount
                val b = candidate.episodeCount
                val mismatch = abs(a - b) >= max(5, (max(a, b) * 0.25).toInt())
                if (mismatch) {
                    structureMismatch = true
                    val penaltyBase = if (formatMismatch) min(rawTitleScore, 0.60) else rawTitleScore
                    structureBonus = if (penaltyBase >= 0.94) -0.05 else -0.10
                } else {
                    structureMatch = true
                    structureBonus = 0.04
                }
            }
            val metadata = metadataEvidence(query, candidate, structureMatch, structureMismatch)
            val yearDelta = if (query.year != null && candidate.year != null) {
                abs(query.year - candidate.year)
            } else null
            val yearOutOfTolerance = yearDelta != null &&
                yearDelta > allowedYearDelta(metadata.signals.size)
            // A long localized subtitle ("Kokuho - Meister des Kabuki") lowers full-title
            // similarity. The base title counts only with matching metadata and a year
            // inside tolerance; more metadata signals allow a larger year gap.
            val baseRescue = !formatMismatch && baseQueryTitle != null &&
                baseTitleScore >= 0.78 && baseTitleScore > rawTitleScore &&
                yearDelta != null && metadata.corroborated && !yearOutOfTolerance
            // A differing format label ("Shorts", "OVA", "Movie" ...) needs independent
            // confirmation. Keep it below the assign thresholds.
            val titleScore = when {
                formatMismatch -> min(rawTitleScore, 0.60)
                candidateBaseExact -> 1.0
                baseRescue -> min(1.0, max(rawTitleScore, baseTitleScore))
                else -> rawTitleScore
            }
            val raw = titleScore + yearBonus + structureBonus
            val base = min(1.0, titleScore + yearBonus)
            val score = when {
                structureMatch -> min(1.0, titleScore + yearBonus + structureBonus)
                structureMismatch -> base + structureBonus
                else -> base
            }
            Scored(
                candidate, titleScore, yearBonus, nearYear, structureMatch, structureMismatch,
                formatMismatch, baseRescue, candidateBaseExact, yearOutOfTolerance,
                metadata.corroborated, metadata.signals, raw, score
            )
        }.sortedWith(
            compareByDescending<Scored> { it.raw }.thenByDescending { it.metadataSignals.size }
        )

        val best = scored.first()
        val secondRaw = scored.getOrNull(1)?.raw ?: 0.0
        val rawMargin = best.raw - secondRaw
        // Two films with the same title and year stay a tie unless one of them has
        // clearly more matching metadata, such as cast, runtime and genres.
        val tiedOthers = scored.drop(1).filter { abs(it.raw - best.raw) < 0.0001 }
        val tieBreak = tiedOthers.isNotEmpty() && best.metadataCorroborated &&
            best.metadataSignals.size >= 2 &&
            tiedOthers.all { it.metadataSignals.size <= best.metadataSignals.size - 2 }
        val margin = if (tieBreak) maxOf(rawMargin, 0.08) else rawMargin
        val rawDecision = coverage(best.score, margin, best.titleScore, best.nearYear)
        val decision = if (best.yearOutOfTolerance && rawDecision.assign) {
            CoverageDecision(ConfidenceBand.MEDIUM, false)
        } else rawDecision
        val evidence = ArrayList<String>()
        if (best.formatMismatch) evidence.add("format_suffix_mismatch")
        if (best.candidateBaseExact) {
            evidence.add("title_candidate_base_match")
            evidence.add("title_base_exact")
        } else if (best.baseRescue) {
            evidence.add("title_base_match")
            evidence.add(if (best.titleScore >= 0.999) "title_base_exact" else "title_similar")
        } else if (best.titleScore >= 0.999) {
            evidence.add("title_exact")
        } else if (best.titleScore >= 0.78) {
            evidence.add("title_similar")
        }
        if (query.year != null && best.candidate.year == query.year) evidence.add("year_exact")
        else if (best.nearYear) evidence.add("year_near")
        if (best.yearOutOfTolerance) evidence.add("year_out_of_tolerance")
        else if (query.year != null && best.candidate.year != null &&
            abs(query.year - best.candidate.year) > 1
        ) evidence.add("year_tolerance")
        if (best.structureMismatch) evidence.add("structure_mismatch")
        best.metadataSignals.forEach { evidence.add("metadata_$it") }
        if (tieBreak) evidence.add("metadata_tie_break")
        evidence.add(if (decision.assign) "coverage_assign" else "coverage_review")

        val exactTitleCount = scored.count { it.titleScore >= 0.999 }
        val oneWordShort = queryTitle.split(Regex("""\s+""")).size == 1 &&
            TitleText.key(queryTitle).length <= 6
        if (oneWordShort && filtered.size > 1 &&
            (query.year == null || filtered.none { it.year == query.year })
        ) {
            return early(
                sourceImdb, sourceIds, "short_title_collision", decision.band, margin, evidence,
                assign = false
            )
        }
        if (query.year == null && exactTitleCount > 1) {
            return early(
                sourceImdb, sourceIds, "ambiguous", decision.band, margin, evidence, assign = false
            )
        }

        // A known source TMDB id is authoritative: when no candidate matches it,
        // the source ids stay and no other film is assigned.
        if (sourceImdb != null && sourceTmdb == null) {
            val same = scored.firstOrNull { it.candidate.ids.imdb == sourceImdb }
            if (same != null && same.titleScore >= 0.999 &&
                (query.year == null || same.candidate.year == null || abs(query.year - same.candidate.year) <= 1)
            ) {
                return MatchResult(
                    MetadataStatus.CONFIRMED, same.candidate.ids, same.candidate,
                    band = decision.band, margin = margin, evidence = evidence, assign = decision.assign
                )
            }
            val exactYear = query.year != null && best.candidate.year == query.year
            if (best.candidate.ids.imdb != null && best.candidate.ids.imdb != sourceImdb &&
                decision.assign && decision.band == ConfidenceBand.HIGH && exactYear
            ) {
                return MatchResult(
                    MetadataStatus.CORRECTED, best.candidate.ids, best.candidate,
                    band = decision.band, margin = margin, evidence = evidence, assign = true
                )
            }
            val ids = same?.candidate?.ids ?: sourceIds ?: ExternalIds(imdb = sourceImdb)
            return MatchResult(
                MetadataStatus.KEPT, ids, best.candidate,
                note = if (decision.assign) "source_not_confirmed" else "coverage_review",
                band = decision.band, margin = margin, evidence = evidence, assign = decision.assign
            )
        }

        if (sourceTmdb != null) {
            return MatchResult(
                MetadataStatus.KEPT, sourceIds ?: ExternalIds(tmdb = sourceTmdb), best.candidate,
                note = if (decision.assign) "source_not_confirmed" else "coverage_review",
                band = decision.band, margin = margin, evidence = evidence, assign = decision.assign
            )
        }

        return if (decision.assign) {
            MatchResult(
                MetadataStatus.FILLED, best.candidate.ids, best.candidate,
                note = if (best.candidate.ids.imdb == null) "identified_without_imdb" else null,
                band = decision.band, margin = margin, evidence = evidence, assign = true
            )
        } else {
            MatchResult(
                MetadataStatus.UNRESOLVED, ExternalIds(), best.candidate,
                note = "coverage_review", band = decision.band, margin = margin,
                evidence = evidence, assign = false
            )
        }
    }

    private fun early(
        sourceImdb: String?,
        sourceIds: ExternalIds? = null,
        note: String,
        band: ConfidenceBand? = null,
        margin: Double? = null,
        evidence: List<String> = emptyList(),
        assign: Boolean = false
    ): MatchResult =
        if (sourceImdb != null || sourceIds != null) {
            MatchResult(
                MetadataStatus.KEPT, sourceIds ?: ExternalIds(imdb = sourceImdb), note = note,
                band = band, margin = margin, evidence = evidence, assign = assign
            )
        } else {
            MatchResult(
                MetadataStatus.UNRESOLVED, ExternalIds(), note = note,
                band = band, margin = margin, evidence = evidence, assign = assign
            )
        }

    private fun hasIdentityId(ids: ExternalIds): Boolean =
        isValidImdb(ids.imdb) || ids.tmdb != null

    private fun identityKey(ids: ExternalIds): String =
        ids.imdb?.takeIf { isValidImdb(it) }?.let { "imdb:$it" }
            ?: ids.tmdb?.let { "tmdb:$it" }
            ?: ""

    private fun yearBonus(a: Int?, b: Int?): Double {
        if (a == null || b == null) return 0.0
        return when (abs(a - b)) {
            0 -> 0.20
            1 -> 0.16
            2 -> 0.12
            3 -> 0.05
            else -> 0.0
        }
    }

    /** More agreeing metadata signals allow a larger year tolerance. */
    private fun allowedYearDelta(signalCount: Int): Int = when {
        signalCount >= 4 -> 5
        signalCount >= 3 -> 3
        else -> 1
    }

    private data class Scored(
        val candidate: MetadataCandidate,
        val titleScore: Double,
        val yearBonus: Double,
        val nearYear: Boolean,
        val structureMatch: Boolean,
        val structureMismatch: Boolean,
        val formatMismatch: Boolean,
        val baseRescue: Boolean,
        val candidateBaseExact: Boolean,
        val yearOutOfTolerance: Boolean,
        val metadataCorroborated: Boolean,
        val metadataSignals: List<String>,
        val raw: Double,
        val score: Double
    )

    private data class MetadataEvidence(
        val signals: List<String>,
        val corroborated: Boolean
    )

    private fun metadataEvidence(
        query: MetadataQuery,
        candidate: MetadataCandidate,
        structureMatch: Boolean,
        structureMismatch: Boolean
    ): MetadataEvidence {
        val signals = ArrayList<String>()
        val queryGenres = query.genres.map(::genreKey).filter { it.isNotEmpty() }.toSet()
        val candidateGenres = candidate.genres.map(::genreKey).filter { it.isNotEmpty() }.toSet()
        if (queryGenres.isNotEmpty() && candidateGenres.isNotEmpty()) {
            val overlap = queryGenres.count { it in candidateGenres }
            if (overlap > 0 && overlap.toDouble() / min(queryGenres.size, candidateGenres.size) >= 0.5) {
                signals.add("genres")
            }
        }
        var runtimeMismatch = false
        val queryRuntime = query.runtimeMinutes
        val candidateRuntime = candidate.runtimeMinutes
        if (queryRuntime != null && candidateRuntime != null && queryRuntime > 0 && candidateRuntime > 0) {
            val diff = abs(queryRuntime - candidateRuntime)
            when {
                diff <= 5 -> signals.add("runtime")
                diff <= 15 -> Unit
                else -> runtimeMismatch = true
            }
        }
        descriptionSimilarity(query.description, candidate.description)?.let {
            if (it >= 0.4) signals.add("description")
        }
        val queryActors = personKeys(query.actors)
        val candidateActors = personKeys(candidate.actors)
        var countedPeople = emptySet<String>()
        personOverlap(queryActors, candidateActors)?.let {
            if (it >= 0.5) {
                signals.add("actors")
                countedPeople = queryActors.intersect(candidateActors)
            }
        }
        val queryDirectors = personKeys(query.directors) - countedPeople
        val candidateDirectors = personKeys(candidate.directors) - countedPeople
        personOverlap(queryDirectors, candidateDirectors)?.let {
            if (it >= 0.5) signals.add("directors")
        }
        val queryCountries = query.countries.map(::countryKey).filter { it.isNotEmpty() }.toSet()
        val candidateCountries = candidate.countries.map(::countryKey).filter { it.isNotEmpty() }.toSet()
        if (queryCountries.isNotEmpty() && candidateCountries.isNotEmpty() &&
            queryCountries.any { it in candidateCountries }
        ) {
            signals.add("country")
        }
        if (structureMatch) signals.add("structure")
        return MetadataEvidence(
            signals = signals,
            corroborated = !runtimeMismatch && !structureMismatch && signals.size >= 2
        )
    }

    private fun genreKey(value: String): String {
        val key = TitleText.key(value)
        if (key.isEmpty() || key in IGNORED_GENRE_KEYS) return ""
        return GENRE_ALIASES[key] ?: key
    }

    private fun personKeys(values: List<String>): Set<String> =
        values.map { TitleText.key(it) }.filter { it.isNotEmpty() }.toSet()

    private fun personOverlap(left: Set<String>, right: Set<String>): Double? {
        if (left.isEmpty() || right.isEmpty()) return null
        val common = left.count { it in right }
        return common.toDouble() / min(left.size, right.size)
    }

    private fun countryKey(value: String): String {
        val key = TitleText.key(value)
        if (key.isEmpty()) return ""
        return COUNTRY_ALIASES[key] ?: key
    }

    private fun descriptionSimilarity(a: String?, b: String?): Double? {
        val left = descriptionWords(a)
        val right = descriptionWords(b)
        if (left.size < 4 || right.size < 4) return null
        val common = left.count { it in right }
        return common.toDouble() / min(left.size, right.size)
    }

    private fun descriptionWords(text: String?): Set<String> =
        TitleText.words(text.orEmpty())
            .filter { it.length >= 4 && it !in DESCRIPTION_STOP }.toSet()

    private val GENRE_ALIASES = mapOf(
        "musik" to "music",
        "komoedie" to "comedy",
        "liebesfilm" to "romance",
        "romanze" to "romance",
        "kriegsfilm" to "war",
        "krieg" to "war",
        "krimi" to "crime",
        "dokumentarfilm" to "documentary",
        "dokumentation" to "documentary",
        "historie" to "history",
        "abenteuer" to "adventure",
        "familie" to "family",
        "sciencefiction" to "scifi",
        "scifi" to "scifi",
        "tvfilm" to "tvmovie",
        "fernsehfilm" to "tvmovie",
        "kriminalfilm" to "crime",
        "doku" to "documentary",
        "geschichte" to "history",
        "liebe" to "romance",
        "romantik" to "romance",
        "zeichentrick" to "animation",
        "alltagsleben" to "sliceoflife",
        "actionabenteuer" to "action",
        "actionundabenteuer" to "action",
        "actionadventure" to "action",
        "actionandadventure" to "action",
        "scifiundfantasy" to "scifi",
        "sciencefictionundfantasy" to "scifi",
        "sciencefictionandfantasy" to "scifi",
        "kriegundpolitik" to "war",
        "warundpolitik" to "war"
    )

    // AniWorld mixes audio/subtitle availability labels into its genre list.
    private val IGNORED_GENRE_KEYS = setOf(
        "ger", "gersub", "gerdub", "eng", "engsub", "engdub", "dub", "sub",
        "german", "english", "deutsch", "deutschsub", "deutschdub",
        "deutschesynchro", "omu", "originalton",
        "dubdeutschesynchronisation", "deutschesynchronisation",
        "subdeutscheuntertitel", "deutscheuntertitel",
        "subenglischeuntertitel", "englischeuntertitel"
    )

    private val TRAILING_NOISE = setOf(
        "the", "der", "die", "das", "a", "an", "ein", "eine", "einen", "und", "of", "von"
    )

    private val COUNTRY_ALIASES = mapOf(
        "japan" to "jp",
        "deutschland" to "de",
        "germany" to "de",
        "vereinigtestaaten" to "us",
        "vereinigtestaatenvonamerika" to "us",
        "unitedstates" to "us",
        "unitedstatesofamerica" to "us",
        "usa" to "us",
        "grossbritannien" to "gb",
        "greatbritain" to "gb",
        "unitedkingdom" to "gb",
        "frankreich" to "fr",
        "france" to "fr",
        "suedkorea" to "kr",
        "southkorea" to "kr",
        "china" to "cn",
        "kanada" to "ca",
        "canada" to "ca"
    )

    private val DESCRIPTION_STOP = setOf(
        "aber", "alle", "auch", "auf", "aus", "bei", "das", "dass", "der", "die",
        "dieser", "dieses", "eine", "einem", "einen", "einer", "eines", "fuer", "hat",
        "hinter", "ihre", "ihrer", "kann", "mit", "nach", "nicht", "oder", "sich", "sie",
        "sind", "ueber", "und", "unter", "vom", "von", "vor", "wenn", "werden", "wird",
        "zwischen", "the", "and", "for", "from", "with", "this", "that", "into", "their",
        "they", "have", "been", "were", "will", "would", "which", "when", "what", "there",
        "about"
    )
}
