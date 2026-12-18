package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.source.Sources
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer
import java.util.Locale

/** Search across all three catalogs at once. */
object SearchLogic {

    private val CONNECTOR_WORD = Regex("""(?i)(?<!\p{L})(?:und|and)(?!\p{L})""")
    private val AMPERSAND = Regex("""\s*[&+]\s*""")
    private val SPACES = Regex("""\s+""")
    private val MARKS = Regex("""\p{M}+""")

    /** Searches movies, series and anime together and joins the results in that order. */
    suspend fun all(query: String): List<Card> = coroutineScope {
        val variants = queries(query)
        if (variants.isEmpty()) return@coroutineScope emptyList()
        val jobs = Kind.entries.map { kind ->
            async { searchKind(kind, variants) }
        }
        val done = jobs.awaitAll()
        if (done.all { it.isFailure }) {
            throw done.first().exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
        }
        merge(done.mapNotNull { it.getOrNull() })
    }

    /** Searches one catalog with every spelling variant and joins the hits. */
    suspend fun one(kind: Kind, query: String): List<Card> {
        val variants = queries(query)
        if (variants.isEmpty()) return emptyList()
        return searchKind(kind, variants).getOrThrow()
    }

    private suspend fun searchKind(kind: Kind, variants: List<String>): Result<List<Card>> =
        coroutineScope {
            val jobs = variants.map { variant ->
                async {
                    try {
                        Result.success(Sources.of(kind).search(variant))
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                }
            }
            val done = jobs.awaitAll()
            if (done.all { it.isFailure }) {
                Result.failure(
                    done.first().exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
                )
            } else {
                Result.success(merge(listOf(done.mapNotNull { it.getOrNull() }.flatten())))
            }
        }

    /**
     * Texts to send to a catalog search. The typed text always comes first.
     * When it uses "und", "and" or "&", the other common spellings are added,
     * so "Dick und Doof" also finds "Dick & Doof" and the other way round.
     */
    fun queries(query: String): List<String> {
        val base = query.trim().replace(SPACES, " ")
        if (base.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        out.add(base)
        // A lone "und", "and" or "&" has no other word to search with.
        if (!words(base).any { it != "und" }) return out.toList()
        fun add(text: String) {
            val clean = text.replace(SPACES, " ").trim()
            if (clean.isNotEmpty() && clean.any { it.isLetterOrDigit() }) out.add(clean)
        }
        if (base.contains('&') || base.contains('+')) {
            val plain = base.replace('+', '&')
            add(AMPERSAND.replace(plain, " und "))
            add(AMPERSAND.replace(plain, " and "))
        } else {
            add(CONNECTOR_WORD.replace(base, "&"))
            add(CONNECTOR_WORD.replace(base, "und"))
            add(CONNECTOR_WORD.replace(base, "and"))
        }
        return out.toList()
    }

    /**
     * Joins the lists in the given order. The same link stays once. The same
     * title stays once per kind. A movie and a movie-like title of another
     * kind are different works, so the movie stays. Between anime and series
     * the anime wins: a series with the same title as an anime is dropped.
     */
    fun merge(lists: List<List<Card>>): List<Card> {
        val animeTitles = HashSet<String>()
        for (list in lists) {
            for (card in list) {
                if (card.kind != Kind.ANIME) continue
                val key = titleKey(card.title)
                if (key.isNotEmpty()) animeTitles.add(key)
            }
        }
        val seenUrls = HashSet<String>()
        val seenTitles = HashSet<String>()
        val out = ArrayList<Card>()
        for (list in lists) {
            for (card in list) {
                if (card.url.isBlank()) continue
                if (!seenUrls.add(card.url)) continue
                val key = titleKey(card.title)
                if (key.isNotEmpty()) {
                    if (card.kind == Kind.SERIES && key in animeTitles) continue
                    if (!seenTitles.add(card.kind.name + "|" + key)) continue
                }
                out.add(card)
            }
        }
        return out
    }

    /**
     * Puts the closest title matches first: exact title, then titles that start
     * with the query, then a whole word, then any other hit. Titles that do not
     * contain the query are dropped when at least one title matches. If no title
     * matches, the list stays as it is (the source may use another name).
     */
    fun relevance(cards: List<Card>, query: String): List<Card> {
        val needle = titleKey(query)
        if (needle.isEmpty()) return cards
        val wanted = words(query)
        fun rank(card: Card): Int {
            val key = titleKey(card.title)
            val titleWords = words(card.title)
            return when {
                key == needle -> 0
                key.startsWith(needle) -> 1
                titleWords.any { it == needle } -> 2
                key.contains(needle) -> 3
                inOrder(titleWords, wanted) -> 4
                else -> 5
            }
        }
        val ranked = cards.sortedBy { rank(it) }
        val matching = ranked.filter { rank(it) < 5 }
        return if (matching.isNotEmpty()) matching else cards
    }

    /** Same spelling rules as the search: "Dick & Doof" and "Dick und Doof" match. */
    fun matches(title: String, query: String): Boolean {
        val needle = titleKey(query)
        if (needle.isEmpty()) return true
        return titleKey(title).contains(needle)
    }

    /** Lower case letters and digits only: "One Piece" and "one-piece!" give the same key. */
    fun titleKey(title: String): String = words(title).joinToString("")

    /**
     * Splits a title into words. "&" and "+" count as "und", the English "and"
     * counts as "und" too, umlauts become ae/oe/ue and accents are dropped.
     */
    private fun words(title: String): List<String> {
        val out = ArrayList<String>()
        val token = StringBuilder()
        fun flush() {
            if (token.isNotEmpty()) {
                val word = token.toString()
                out.add(if (word == "and") "und" else word)
                token.setLength(0)
            }
        }
        for (ch in fold(title)) {
            when {
                ch.isLetterOrDigit() -> token.append(ch)
                ch == '&' || ch == '+' -> {
                    flush()
                    out.add("und")
                }
                else -> flush()
            }
        }
        flush()
        return out
    }

    /** Lower case, umlauts spelled out, accents dropped: "Pokémon" -> "pokemon". */
    private fun fold(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
        return MARKS.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
    }

    /** True when every [wanted] word appears in [title] in the same order. */
    private fun inOrder(title: List<String>, wanted: List<String>): Boolean {
        if (wanted.isEmpty()) return false
        var at = 0
        for (word in title) {
            if (at < wanted.size && word == wanted[at]) at += 1
        }
        return at == wanted.size
    }
}
