package de.nova.player.metadata

import de.nova.player.core.Kind
import de.nova.player.data.SearchLogic
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object MetadataMatcher {

    private val IMDB = Regex("""tt\d{5,}""")
    private val YEAR = Regex("""(?:19|20)\d{2}""")

    fun parseYear(text: String?): Int? = text?.let { YEAR.find(it)?.value?.toIntOrNull() }

    fun isValidImdb(id: String?): Boolean = id != null && IMDB.matches(id)

    fun similarity(a: String, b: String): Double {
        val x = SearchLogic.titleKey(a)
        val y = SearchLogic.titleKey(b)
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

    private fun bigrams(text: String): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (i in 0 until text.length - 1) {
            val gram = text.substring(i, i + 2)
            out[gram] = (out[gram] ?: 0) + 1
        }
        return out
    }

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
        val allowed = when (query.kind) {
            Kind.MOVIE -> setOf(MediaType.MOVIE)
            Kind.SERIES -> setOf(MediaType.SHOW)
            Kind.ANIME -> setOf(MediaType.MOVIE, MediaType.SHOW)
        }
        val valid = candidates
            .filter { isValidImdb(it.ids.imdb) && it.type in allowed }
            .distinctBy { it.ids.imdb }
        val filtered = if (query.kind == Kind.ANIME && episodeCount != null && episodeCount > 1) {
            valid.filter { it.type != MediaType.MOVIE }
        } else valid
        if (filtered.isEmpty()) {
            val note = if (query.kind == Kind.ANIME && episodeCount != null && episodeCount > 1 &&
                valid.isNotEmpty() && valid.all { it.type == MediaType.MOVIE }
            ) "movie_for_multi_episode" else "no_match"
            return MatchResult(MetadataStatus.UNRESOLVED, ExternalIds(), note = note)
        }

        val scored = filtered.map { candidate ->
            val titleScore = similarity(query.title, candidate.title)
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
                    structureBonus = if (titleScore >= 0.94) -0.05 else -0.10
                } else {
                    structureMatch = true
                    structureBonus = 0.04
                }
            }
            val raw = titleScore + yearBonus + structureBonus
            val base = min(1.0, titleScore + yearBonus)
            val score = when {
                structureMatch -> min(1.0, titleScore + yearBonus + structureBonus)
                structureMismatch -> base + structureBonus
                else -> base
            }
            Scored(candidate, titleScore, yearBonus, nearYear, structureMatch, structureMismatch, raw, score)
        }.sortedByDescending { it.raw }

        val best = scored.first()
        val secondRaw = scored.getOrNull(1)?.raw ?: 0.0
        val margin = best.raw - secondRaw
        val decision = coverage(best.score, margin, best.titleScore, best.nearYear)
        val evidence = ArrayList<String>()
        if (best.titleScore >= 0.999) evidence.add("title_exact")
        else if (best.titleScore >= 0.78) evidence.add("title_similar")
        if (query.year != null && best.candidate.year == query.year) evidence.add("year_exact")
        else if (best.nearYear) evidence.add("year_near")
        if (best.structureMismatch) evidence.add("structure_mismatch")
        evidence.add(if (decision.assign) "coverage_assign" else "coverage_review")

        val exactTitleCount = filtered.count { similarity(query.title, it.title) >= 0.999 }
        val oneWordShort = query.title.trim().split(Regex("""\s+""")).size == 1 &&
            SearchLogic.titleKey(query.title).length <= 6
        if (oneWordShort && filtered.size > 1 &&
            (query.year == null || filtered.none { it.year == query.year })
        ) {
            return MatchResult(
                MetadataStatus.UNRESOLVED, ExternalIds(), note = "short_title_collision",
                band = decision.band, margin = margin, evidence = evidence, assign = false
            )
        }
        if (query.year == null && exactTitleCount > 1) {
            return MatchResult(
                MetadataStatus.UNRESOLVED, ExternalIds(), note = "ambiguous",
                band = decision.band, margin = margin, evidence = evidence, assign = false
            )
        }

        val sourceImdb = query.sourceImdb?.takeIf { isValidImdb(it) }
        if (sourceImdb != null) {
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
            if (best.candidate.ids.imdb != sourceImdb && decision.assign &&
                decision.band == ConfidenceBand.HIGH && exactYear
            ) {
                return MatchResult(
                    MetadataStatus.CORRECTED, best.candidate.ids, best.candidate,
                    band = decision.band, margin = margin, evidence = evidence, assign = true
                )
            }
            val ids = same?.candidate?.ids ?: ExternalIds(imdb = sourceImdb)
            return MatchResult(
                MetadataStatus.KEPT, ids, best.candidate,
                note = if (decision.assign) "source_not_confirmed" else "coverage_review",
                band = decision.band, margin = margin, evidence = evidence, assign = decision.assign
            )
        }

        return if (decision.assign) {
            MatchResult(
                MetadataStatus.FILLED, best.candidate.ids, best.candidate,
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

    private data class Scored(
        val candidate: MetadataCandidate,
        val titleScore: Double,
        val yearBonus: Double,
        val nearYear: Boolean,
        val structureMatch: Boolean,
        val structureMismatch: Boolean,
        val raw: Double,
        val score: Double
    )
}
