package de.nova.player.data

import de.nova.player.core.Genre
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Genre choices the user confirmed by going from the genre bar to the covers.
 * Stored per profile and category, so the order can follow the user's habits.
 */
internal typealias GenreUsageData = Map<String, Map<String, Map<String, Int>>>

internal object GenreUsage {

    private val json = Json { ignoreUnknownKeys = true }
    private val mapSerializer = MapSerializer(
        String.serializer(),
        MapSerializer(
            String.serializer(),
            MapSerializer(String.serializer(), Int.serializer())
        )
    )

    fun decode(text: String?): GenreUsageData = text?.let {
        runCatching { json.decodeFromString(mapSerializer, it) }.getOrNull()
    } ?: emptyMap()

    fun encode(data: GenreUsageData): String = json.encodeToString(mapSerializer, data)

    fun counts(data: GenreUsageData, profile: String, kind: String): Map<String, Int> =
        data[profile]?.get(kind).orEmpty()

    /** Adds one confirmed choice for [profile], [kind] and [slug]. */
    fun increment(
        data: GenreUsageData,
        profile: String,
        kind: String,
        slug: String,
        max: Int = 1000
    ): GenreUsageData {
        if (slug.isBlank()) return data
        val old = counts(data, profile, kind)
        val next = (old[slug] ?: 0).coerceAtMost(max - 1) + 1
        return data + (profile to (data[profile].orEmpty() + (kind to (old + (slug to next)))))
    }

    /** Most used genres first. Equal counts keep their original order. */
    fun ordered(genres: List<Genre>, counts: Map<String, Int>): List<Genre> =
        genres.sortedWith(compareByDescending { counts[it.slug] ?: 0 })
}
