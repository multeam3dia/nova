package de.nova.player.source

import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.SourceId
import de.nova.player.data.Settings
import de.nova.player.data.TitleText
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** One person from the TMDB people search, before the source URL is built. */
internal data class DirectoryPerson(val id: Int, val name: String, val department: String?)

/**
 * Finds people for the second movie source over the TMDB people search. The
 * lookups are installed by the app (when metadata services are on) and in
 * tests. Only actors and directors are kept.
 */
internal object HdFilmePeople {

    @Volatile
    var lookup: (suspend (String) -> List<DirectoryPerson>)? = null

    @Volatile
    var onTrace: ((String) -> Unit)? = null

    suspend fun search(query: String): List<PersonHit> {
        if (query.isBlank()) return emptyList()
        val find = lookup ?: return emptyList()
        val people = try {
            find(query.trim())
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onTrace?.invoke(
                "Personensuche fehlgeschlagen: ${t.javaClass.simpleName}: ${t.message.orEmpty()}"
            )
            return emptyList()
        }
        return people
            .filter { roleOf(it.department) != null && matchesName(it.name, query) }
            .distinctBy { "${it.department}|${it.id}" }
            .take(6)
            .map { person ->
                PersonHit(
                    name = person.name.trim(),
                    url = personUrl(person),
                    role = roleOf(person.department),
                    source = SourceId.HD_FILME,
                    kind = Kind.MOVIE,
                    tmdbId = person.id
                )
            }
    }

    fun clear() {
        lookup = null
        onTrace = null
    }

    /** Connects the TMDB people search; runs only while metadata services are on. */
    fun install(settings: Flow<Settings>, embeddedToken: String, trace: (String) -> Unit = {}) {
        onTrace = trace
        lookup = { query ->
            val prefs = settings.first()
            if (!prefs.metadataServicesEnabled) {
                emptyList()
            } else {
                val token = prefs.tmdbToken.ifBlank { embeddedToken }.trim()
                if (token.isBlank()) {
                    emptyList()
                } else {
                    TmdbClient(token).searchPeople(query).map { person ->
                        DirectoryPerson(person.id, person.name, person.department)
                    }
                }
            }
        }
    }

    internal fun slug(name: String): String = TitleText.words(name).joinToString("-")

    internal fun roleOf(department: String?): String? =
        when (department?.trim()?.lowercase()) {
            "acting" -> "Schauspieler"
            "directing" -> "Regisseur"
            else -> null
        }

    internal fun personUrl(person: DirectoryPerson): String {
        val path = if (person.department?.trim()?.equals("Directing", ignoreCase = true) == true) {
            "director"
        } else {
            "actors"
        }
        return "${HdFilmeSource.CANONICAL_ORIGIN}/$path/${slug(person.name)}-${person.id}"
    }

    internal fun matchesName(name: String, query: String): Boolean {
        val wanted = TitleText.words(query)
        if (wanted.isEmpty()) return false
        val have = TitleText.words(name)
        return wanted.all { it in have }
    }
}
