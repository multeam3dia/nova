package de.nova.player.data

/** Areas where buttons can show a short description. */
enum class ButtonHelpArea(val label: String) {
    HOME("Start"),
    SEARCH("Suche"),
    PERSON("Personen"),
    LIBRARY("Meine Liste"),
    CONTINUE("Weiterschauen"),
    DETAIL("Titelseite"),
    PLAYER("Player"),
    SETTINGS("Einstellungen")
}

/** Choices for the areas that show the button descriptions. */
object ButtonHelpLogic {
    /** Start and settings are off by default. */
    val defaultAreas: Set<String> = ButtonHelpArea.entries
        .filter { it != ButtonHelpArea.HOME && it != ButtonHelpArea.SETTINGS }
        .map { it.name }
        .toSet()

    private val areaNames: Set<String> = ButtonHelpArea.entries.map { it.name }.toSet()

    /** Reads the stored area list. A missing value means the default areas. */
    fun parseAreas(raw: String?): Set<String> {
        if (raw == null) return defaultAreas
        return raw.split(",")
            .map { it.trim() }
            .filter { it in areaNames }
            .toSet()
    }

    /** Stores the areas as a stable comma list. */
    fun encodeAreas(areas: Set<String>): String =
        ButtonHelpArea.entries.filter { it.name in areas }.joinToString(",") { it.name }

    /**
     * True when buttons in [area] show the description by themselves after the
     * wait. A long press, the menu key and the held select key work everywhere.
     */
    fun timeEnabled(areas: Set<String>, area: ButtonHelpArea): Boolean = area.name in areas

    /** Reads the old on/off switch: off stays off everywhere, otherwise the default areas. */
    fun parseLegacy(enabled: Boolean?): Set<String> =
        if (enabled == false) emptySet() else defaultAreas
}
