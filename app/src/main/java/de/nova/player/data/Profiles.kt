package de.nova.player.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Names and rules for the profiles. The first profile keeps the old database name. */
object Profiles {

    const val DEFAULT = LibraryStore.DEFAULT_PROFILE
    const val MAX = 6
    const val MAX_NAME = 20

    private val json = Json { ignoreUnknownKeys = true }

    fun label(id: String): String = if (id == DEFAULT) "Standard" else id

    /** Reads the stored list. The default profile is always present and first. */
    fun decode(text: String?): List<String> {
        val stored = text?.let {
            runCatching {
                json.decodeFromString(ListSerializer(String.serializer()), it)
            }.getOrNull()
        }.orEmpty()
        val clean = stored
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= MAX_NAME }
            .distinct()
        return listOf(DEFAULT) + clean.filter { it != DEFAULT }
    }

    fun encode(list: List<String>): String =
        json.encodeToString(ListSerializer(String.serializer()), list)

    /** A new profile name, or null when it is empty, too long or already in use. */
    fun newName(list: List<String>, raw: String): String? {
        val name = raw.trim().replace(Regex("\\s+"), " ")
        if (name.isEmpty() || name.length > MAX_NAME) return null
        if (list.size >= MAX) return null
        if (list.any { label(it).equals(name, ignoreCase = true) }) return null
        return name
    }
}
