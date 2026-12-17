package de.nova.player.update

/** One line of the short release summary in the update dialog. */
data class ReleaseNoteLine(val text: String, val bullet: Boolean = false)

/**
 * Turns a GitHub release body into a short plain-text summary for the update
 * dialog. Markdown markers go away, code blocks and headings are skipped, and
 * soft-wrapped lines join into one paragraph. Long text is cut at a word
 * boundary, so the dialog stays readable and small on every screen.
 */
object ReleaseNotes {
    /** More of a release body is not needed for the short summary. */
    const val MAX_RAW_CHARS = 2000
    const val MAX_LINES = 5
    const val MAX_LINE_CHARS = 240
    const val MAX_TOTAL_CHARS = 400

    private val BULLET = Regex("""^(?:[-*+•]|\d+[.)])\s+""")
    private val CHECKBOX = Regex("""^\[[ xX]]\s+""")
    private val RULE = Regex("""^([-*_])\1{2,}$""")
    private val LINK = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val BOLD = Regex("""(\*\*|__)(.+?)\1""")
    private val ITALIC_STAR = Regex("""(?<!\*)\*(?!\*)(.+?)(?<!\*)\*(?!\*)""")
    private val ITALIC_UNDER = Regex("""(?<![A-Za-z0-9_])_(?!_)(.+?)(?<!_)_(?![A-Za-z0-9_])""")
    private val CODE = Regex("""`+([^`]*)`+""")
    private val TAG = Regex("""<[^>]+>""")
    private val SPACES = Regex("""\s+""")

    fun summary(raw: String): List<ReleaseNoteLine> {
        if (raw.isBlank()) return emptyList()
        val blocks = mutableListOf<ReleaseNoteLine>()
        val paragraph = StringBuilder()
        fun flushParagraph() {
            if (paragraph.isEmpty()) return
            val text = clean(paragraph.toString())
            paragraph.setLength(0)
            if (text.isNotEmpty()) blocks += ReleaseNoteLine(text, bullet = false)
        }

        var inCode = false
        var inComment = false
        for (rawLine in raw.replace("\r\n", "\n").replace('\r', '\n').lineSequence()) {
            val trimmed = rawLine.trim()
            if (inComment) {
                if (trimmed.contains("-->")) inComment = false
                continue
            }
            if (trimmed.startsWith("<!--")) {
                if (!trimmed.contains("-->")) inComment = true
                flushParagraph()
                continue
            }
            if (trimmed.startsWith("```")) {
                inCode = !inCode
                flushParagraph()
                continue
            }
            if (inCode) continue
            if (trimmed.isEmpty()) {
                flushParagraph()
                continue
            }
            // Headings, images and horizontal rules are not part of the summary.
            if (trimmed.startsWith("#") || trimmed.startsWith("![") || RULE.matches(trimmed)) {
                flushParagraph()
                continue
            }
            val bulletMatch = BULLET.find(trimmed)
            if (bulletMatch != null) {
                flushParagraph()
                val text = clean(trimmed.substring(bulletMatch.range.last + 1))
                    .replace(CHECKBOX, "")
                if (text.isNotEmpty()) blocks += ReleaseNoteLine(text, bullet = true)
            } else {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(trimmed)
            }
        }
        flushParagraph()

        val lines = mutableListOf<ReleaseNoteLine>()
        var total = 0
        for (block in blocks) {
            if (lines.size >= MAX_LINES) break
            val room = minOf(MAX_LINE_CHARS, MAX_TOTAL_CHARS - total)
            if (room < 20) break
            val cut = block.text.length > room
            val shown = if (cut) cutAtWord(block.text, room) else block.text
            lines += ReleaseNoteLine(shown, block.bullet)
            total += shown.length
            if (cut) break
        }
        return lines
    }

    /** The summary as plain lines for text-only places like the settings hint. */
    fun summaryText(raw: String): String =
        summary(raw).joinToString("\n") { line ->
            if (line.bullet) "• ${line.text}" else line.text
        }

    private fun clean(value: String): String =
        value
            .replace(LINK, "$1")
            .replace(BOLD, "$2")
            .replace(ITALIC_STAR, "$1")
            .replace(ITALIC_UNDER, "$1")
            .replace(CODE, "$1")
            .replace(TAG, "")
            .replace(SPACES, " ")
            .trim()

    private fun cutAtWord(text: String, max: Int): String {
        val limit = (max - 1).coerceAtLeast(1)
        var cut = text.lastIndexOf(' ', limit)
        if (cut < limit / 2) cut = limit
        return text.substring(0, cut).trimEnd(' ', ',', ';', ':', '.') + "…"
    }
}
