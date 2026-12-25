package de.nova.player.update

/**
 * Compares versions like "0.1.0" and "v0.2.0".
 * A tag may carry a leading "v" and a suffix like "-beta".
 */
object Version {

    fun numbers(version: String): List<Int> = version
        .trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .split('.', '_')
        .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /**
     * Numeric version code for [version], e.g. 0.9.99 -> 90099. The build uses
     * the same rule, so local and CI builds of a version share the code and a
     * newer version always has a higher code.
     */
    fun codeOf(version: String): Int {
        val parts = numbers(version)
        val major = parts.getOrElse(0) { 0 }.coerceIn(0, 200)
        val minor = parts.getOrElse(1) { 0 }.coerceIn(0, 999)
        val patch = parts.getOrElse(2) { 0 }.coerceIn(0, 9999)
        return major * 10_000_000 + minor * 10_000 + patch
    }

    /** True when [candidate] is newer than [current]. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = numbers(candidate)
        val b = numbers(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
