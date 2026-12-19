package de.nova.player.skip

import kotlinx.coroutines.CancellationException

class SkipRepository(
    private val providers: List<SkipProvider>,
    private val store: SkipStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {}
) {
    suspend fun load(query: SkipQuery): SkipResult {
        val key = SkipStore.key(query)
        val cached = store.getCached(key, now())
        if (cached != null) return SkipResult(cached.stamps, cached.source, true)

        var hadError = false
        for (provider in providers) {
            if (query.kind !in provider.supportedKinds) continue
            val stamps = try {
                provider.fetch(query)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                hadError = true
                onError(t)
                continue
            }
            if (stamps.isNotEmpty()) {
                val sorted = stamps.sortedBy { it.startMs }
                store.put(key, sorted, now(), provider.name)
                return SkipResult(sorted, provider.name, false)
            }
        }
        if (!hadError) store.put(key, emptyList(), now())
        return SkipResult(emptyList(), null, false)
    }
}
