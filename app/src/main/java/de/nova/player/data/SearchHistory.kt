package de.nova.player.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The last few search terms. Newest first, no duplicates. Kept pure so a unit
 * test can check it without Android.
 */
object SearchHistory {

    const val MAX = 5

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(String.serializer())

    fun add(existing: List<String>, text: String): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return existing
        return (listOf(clean) + existing.filterNot { it.equals(clean, ignoreCase = true) })
            .take(MAX)
    }

    fun decode(text: String?): List<String> =
        text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
            ?.take(MAX)
            .orEmpty()

    fun encode(list: List<String>): String = json.encodeToString(serializer, list.take(MAX))
}
