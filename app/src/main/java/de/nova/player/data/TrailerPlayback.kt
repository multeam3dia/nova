package de.nova.player.data

/** Where a trailer opens: in Nova itself, or in YouTube or the browser. */
enum class TrailerPlayback(val label: String) {
    IN_APP("In Nova"),
    EXTERNAL("YouTube/Browser");

    companion object {
        fun parse(raw: String?): TrailerPlayback? =
            entries.firstOrNull { it.name == raw }

        /**
         * The default depends on the device: on TV the trailer plays in Nova,
         * on a phone it opens in YouTube or the browser.
         */
        fun resolve(setting: String?, tv: Boolean): TrailerPlayback =
            parse(setting) ?: if (tv) IN_APP else EXTERNAL
    }
}
