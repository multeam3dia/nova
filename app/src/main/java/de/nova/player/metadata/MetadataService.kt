package de.nova.player.metadata

import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class MetadataService(
    private val scope: CoroutineScope,
    private val store: MetadataStore,
    private val corrections: () -> MetadataCorrections,
    private val loadDetails: suspend (Kind, String) -> Details?,
    private val tmdbToken: suspend () -> String,
    private val mdbAuth: suspend () -> MdbListAuth?,
    private val newResolver: (MetadataProvider?, MetadataProvider?, MetadataCorrections) -> MetadataResolver,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {}
) {
    private val running = HashSet<String>()

    fun ensure(kind: Kind, pageUrl: String, title: String) {
        val titleUrl = try {
            Sources.of(kind).titleUrl(pageUrl)
        } catch (t: Throwable) {
            return
        }
        synchronized(running) {
            if (!running.add(titleUrl)) return
        }
        scope.launch {
            try {
                resolve(kind, titleUrl, title)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                onError(t)
            } finally {
                synchronized(running) { running.remove(titleUrl) }
            }
        }
    }

    suspend fun resolve(kind: Kind, titleUrl: String, title: String): TitleMetadata? {
        val token = try {
            tmdbToken()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            ""
        }
        val auth = try {
            mdbAuth()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            null
        }
        val currentCorrections = corrections()
        val old = store.get(titleUrl)
        if (currentCorrections.get(titleUrl) == null && old != null &&
            !MetadataPolicy.isDue(old, now(), hasMdbList = auth != null)
        ) {
            return old
        }
        val details = try {
            loadDetails(kind, titleUrl)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            null
        }
        val query = MetadataQuery(
            key = titleUrl,
            title = details?.title?.takeIf { it.isNotBlank() } ?: title,
            year = MetadataMatcher.parseYear(details?.year),
            kind = kind,
            source = Sources.of(kind).id,
            sourceImdb = details?.imdbId
        )
        val tmdb = token.trim().takeIf { it.isNotBlank() }?.let(::TmdbClient)
        val mdb = auth?.let(::MdbListClient)
        return newResolver(tmdb, mdb, currentCorrections).resolve(query)
    }
}
