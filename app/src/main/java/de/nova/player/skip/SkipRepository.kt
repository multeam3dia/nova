package de.nova.player.skip

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SkipRepository(
    private val providers: List<SkipProvider>,
    private val store: SkipStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (String, Throwable) -> Unit = { _, _ -> }
) {
    suspend fun load(query: SkipQuery): SkipResult = withContext(Dispatchers.IO) {
        val key = SkipStore.key(query)
        val cached = store.getCached(key, now())
        if (cached != null) {
            return@withContext SkipResult(cached.stamps, cached.source, true)
        }

        var hadError = false
        val attempts = ArrayList<SkipAttempt>()
        for (provider in providers) {
            if (query.kind !in provider.supportedKinds) continue
            val stamps = try {
                provider.fetch(query)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                hadError = true
                attempts.add(
                    SkipAttempt(
                        provider.name,
                        error = "${t.javaClass.simpleName}: ${t.message.orEmpty()}"
                    )
                )
                onError(provider.name, t)
                continue
            }
            attempts.add(SkipAttempt(provider.name, count = stamps.size))
            if (stamps.isNotEmpty()) {
                val sorted = stamps.sortedBy { it.startMs }
                store.put(key, sorted, now(), provider.name)
                return@withContext SkipResult(sorted, provider.name, false, attempts)
            }
        }
        if (!hadError) store.put(key, emptyList(), now())
        SkipResult(emptyList(), null, false, attempts)
    }
}
