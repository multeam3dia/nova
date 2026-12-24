package de.nova.player.data

/** Name of the saved-title list: Merkliste (default) or Favoritenliste. */
enum class WatchlistLabel(val label: String) {
    MERKLISTE("Merkliste"),
    FAVORITEN("Favoritenliste");

    /** Text of the button that adds a title to the list. */
    val button: String get() = if (this == MERKLISTE) "Merken" else "Favoriten"

    /** Text of the same button while the title is in the list. */
    val savedButton: String get() = if (this == MERKLISTE) "In Merkliste" else "In Favoriten"

    companion object {
        val DEFAULT = MERKLISTE

        /** Reads a stored value. An unknown value falls back to the default. */
        fun parse(raw: String?): WatchlistLabel = valid(raw) ?: DEFAULT

        /** Reads a stored value, or null when it is unknown. */
        fun valid(raw: String?): WatchlistLabel? =
            entries.firstOrNull { it.name == raw?.trim() }
    }
}
