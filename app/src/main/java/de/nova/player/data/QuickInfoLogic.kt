package de.nova.player.data

/** Areas where the quick info can open after the focus wait. */
enum class QuickInfoArea(val label: String) {
    HOME("Startseite"),
    SEARCH("Suche"),
    PERSON("Personen"),
    LIBRARY("Meine Liste"),
    CONTINUE("Weiterschauen-Kacheln")
}

/** Choices for the quick info trigger time and the areas that use it. */
object QuickInfoLogic {
    const val DEFAULT_DELAY_SECONDS = 6

    /** Trigger times in seconds that the settings offer. */
    val delayChoices: List<Int> = listOf(2, 4, 6, 8)

    /** All areas are on by default. */
    val defaultAreas: Set<String> = QuickInfoArea.entries.map { it.name }.toSet()

    private val areaNames: Set<String> = QuickInfoArea.entries.map { it.name }.toSet()

    /** Keeps a stored value inside the allowed range. */
    fun parseDelay(rawSeconds: Int?): Int =
        (rawSeconds ?: DEFAULT_DELAY_SECONDS).coerceIn(1, 15)

    /** Reads the stored area list. A missing value means all areas. */
    fun parseAreas(raw: String?): Set<String> {
        if (raw == null) return defaultAreas
        return raw.split(",")
            .map { it.trim() }
            .filter { it in areaNames }
            .toSet()
    }

    /** Stores the areas as a stable comma list. */
    fun encodeAreas(areas: Set<String>): String =
        QuickInfoArea.entries.filter { it.name in areas }.joinToString(",") { it.name }

    /** Wait in milliseconds for the stored seconds. */
    fun delayMs(seconds: Int): Long = parseDelay(seconds) * 1000L

    /** True when the quick info opens by itself in [area]. */
    fun timeEnabled(areas: Set<String>, area: QuickInfoArea): Boolean = area.name in areas

    /** Trigger label, e.g. "4 s". */
    fun delayLabel(seconds: Int): String = "${parseDelay(seconds)} s"
}
