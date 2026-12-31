package de.nova.player.data

import java.text.Normalizer
import java.util.Locale

/** Shared spelling rules for search and metadata matching. */
internal object TitleText {

    private val PAREN_YEAR = Regex("""\s*[（(](?:19|20)\d{2}[）)]\s*$""")
    private val RELEASE_TAG = Regex("""(?i)\s*\*[a-z0-9]{2,7}\*\s*$""")

    /** Removes a trailing release year in parentheses and tags like "*TS*". */
    fun cleanTitle(title: String): String {
        val trimmed = title.trim()
        var text = PAREN_YEAR.replace(trimmed, "").trim()
        while (RELEASE_TAG.containsMatchIn(text)) {
            text = RELEASE_TAG.replace(text, "").trim()
        }
        return text.ifEmpty { trimmed }
    }

    /** Lower case letters and digits only: "One Piece" and "one-piece!" give the same key. */
    fun key(title: String): String = words(title).joinToString("")

    /**
     * Splits a title into words. "&" and "+" count as "und", the English "and"
     * counts as "und" too, umlauts become ae/oe/ue and accents are dropped.
     * Latin ligatures are spelled out; combining marks on other scripts
     * (for example Japanese kana) stay intact.
     */
    fun words(title: String): List<String> {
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
                ch.isLetterOrDigit() || isMark(ch) -> token.append(ch)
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

    private fun isMark(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun fold(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
            .replace("æ", "ae")
            .replace("œ", "oe")
            .replace("ø", "o")
            .replace("ł", "l")
            .replace("đ", "d")
            .replace("ð", "d")
            .replace("þ", "th")
        val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
        val out = StringBuilder()
        var latinBase = false
        for (ch in decomposed) {
            if (isMark(ch)) {
                if (!latinBase) out.append(ch)
            } else {
                out.append(ch)
                latinBase = ch in 'a'..'z'
            }
        }
        return out.toString()
    }
}
