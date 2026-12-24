package de.nova.player.data

import de.nova.player.core.Kind

/** Order of the main categories and the sections on the home screen. */
object HomeOrder {
    /** Stable keys of the home sections in their default order. */
    val sectionKeys: List<String> = listOf("POPULAR", "ALPHABET", "GENRE", "SEARCH")

    /** Stable keys of the main categories in their default order. */
    val kindNames: List<String> = Kind.entries.map { it.name }

    fun sectionLabel(key: String): String = when (key) {
        "POPULAR" -> "Beliebt"
        "ALPHABET" -> "A–Z"
        "GENRE" -> "Genre"
        "SEARCH" -> "Suche"
        else -> key
    }

    fun kindLabel(name: String): String =
        Kind.entries.firstOrNull { it.name == name }?.label ?: name

    /** The main categories in the stored order, with missing ones at the end. */
    fun orderedKinds(order: Collection<String>): List<Kind> =
        normalize(order, kindNames).mapNotNull { name ->
            Kind.entries.firstOrNull { it.name == name }
        }

    /** Reads a stored order. Unknown keys are dropped, missing ones go to the end. */
    fun decode(raw: String?, defaults: List<String>): List<String> =
        normalize(raw.orEmpty().split(","), defaults)

    /** Keeps valid keys in their order and adds missing ones at the end. */
    fun normalize(order: Collection<String>, defaults: List<String>): List<String> {
        val valid = order.map { it.trim() }.filter { it in defaults }.distinct()
        return valid + defaults.filter { it !in valid }
    }

    fun encode(order: List<String>): String = order.joinToString(",")

    /** Moves one entry by [delta] places. An invalid move keeps the order. */
    fun move(order: List<String>, index: Int, delta: Int): List<String> {
        val target = index + delta
        if (index !in order.indices || target !in order.indices) return order
        val next = order.toMutableList()
        val item = next.removeAt(index)
        next.add(target, item)
        return next
    }
}
