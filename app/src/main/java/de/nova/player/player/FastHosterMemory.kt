package de.nova.player.player

/**
 * Remembers the fastest working provider per title, so the next episode or the
 * next start checks it first. Stored as a small text list, newest title first.
 */
object FastHosterMemory {
    const val MAX_TITLES = 200

    fun hoster(stored: Map<String, String>, titleKey: String): String =
        stored[titleKey].orEmpty()

    fun remember(
        stored: Map<String, String>,
        titleKey: String,
        hoster: String,
        max: Int = MAX_TITLES
    ): Map<String, String> {
        val key = titleKey.trim()
        val name = hoster.trim()
        if (key.isEmpty() || name.isEmpty()) return stored
        if (stored[key] == name) return stored
        val limit = max.coerceAtLeast(1)
        val out = LinkedHashMap<String, String>()
        out[key] = name
        for ((oldKey, oldHoster) in stored) {
            if (oldKey == key || out.size >= limit) continue
            out[oldKey] = oldHoster
        }
        return out
    }

    /** Removes the remembered provider of [titleKey], e.g. after a slow start. */
    fun forget(stored: Map<String, String>, titleKey: String): Map<String, String> {
        val key = titleKey.trim()
        if (key.isEmpty() || key !in stored) return stored
        return stored.filterKeys { it != key }
    }

    fun encode(stored: Map<String, String>): String =
        stored.entries.joinToString("\n") { (key, hoster) -> "$key\t$hoster" }

    fun decode(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (line in raw.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val key = line.substring(0, tab).trim()
            val hoster = line.substring(tab + 1).trim()
            if (key.isNotEmpty() && hoster.isNotEmpty()) out[key] = hoster
        }
        return out
    }
}
