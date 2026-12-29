package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.PersonHit
import de.nova.player.core.PersonLink
import de.nova.player.core.SourceId
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Loads the works of a person from all sources of their chip and joins them. */
internal object PersonWorks {

    private fun links(person: PersonHit): List<PersonLink> {
        val out = ArrayList<PersonLink>()
        if (person.url.isNotBlank()) out.add(PersonLink(person.source, person.url))
        for (link in person.extraLinks) {
            if (link.url.isNotBlank()) out.add(link)
        }
        return out.distinctBy { it.source.name + "|" + it.url.trim() }
    }

    suspend fun load(
        person: PersonHit,
        extraMovieSource: Boolean = true,
        trace: (String) -> Unit = {}
    ): List<Card> = coroutineScope {
        val links = links(person).filter {
            extraMovieSource || it.source != SourceId.HD_FILME
        }
        if (links.isEmpty()) return@coroutineScope emptyList()
        val jobs = links.map { link ->
            async {
                try {
                    Result.success(Sources.byId(link.source).personWorks(link.url))
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    trace(
                        "Person-Werke: Quelle=${link.source.name}, URL=${link.url}, " +
                            "Fehler=${t.javaClass.simpleName}: ${t.message.orEmpty()}"
                    )
                    Result.failure<List<Card>>(t)
                }
            }
        }
        val done = jobs.awaitAll()
        if (done.all { it.isFailure }) {
            throw done.first().exceptionOrNull() ?: IllegalStateException("Keine Personenwerke geladen.")
        }
        SearchLogic.merge(done.mapNotNull { it.getOrNull() }, trace)
    }

    fun encodeExtra(links: List<PersonLink>): String =
        links
            .filter { it.url.isNotBlank() }
            .distinctBy { it.source.name + "|" + it.url.trim() }
            .joinToString("\n") { "${it.source.name}|${it.url}" }

    fun decodeExtra(raw: String): List<PersonLink> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<PersonLink>()
        for (line in raw.split('\n')) {
            val text = line.trim()
            if (text.isEmpty()) continue
            val at = text.indexOf('|')
            if (at <= 0) continue
            val sourceName = text.substring(0, at).trim()
            val source = SourceId.entries.firstOrNull { it.name == sourceName } ?: continue
            val url = text.substring(at + 1).trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            out.add(PersonLink(source, url))
        }
        return out.distinctBy { it.source.name + "|" + it.url }
    }
}
