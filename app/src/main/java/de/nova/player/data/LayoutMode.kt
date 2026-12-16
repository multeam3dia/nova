package de.nova.player.data

/** The user can pick the layout by hand when the device is not detected right. */
enum class LayoutMode(val label: String) {
    AUTO("Automatisch"),
    TV("TV"),
    PHONE("Handy");

    companion object {
        fun parse(raw: String?): LayoutMode =
            entries.firstOrNull { it.name == raw } ?: AUTO

        /** True when the TV layout is used. [detectedTv] comes from the device. */
        fun usesTv(mode: String?, detectedTv: Boolean): Boolean = when (parse(mode)) {
            AUTO -> detectedTv
            TV -> true
            PHONE -> false
        }
    }
}
