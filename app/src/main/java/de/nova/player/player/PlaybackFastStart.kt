package de.nova.player.player

import de.nova.player.core.Hoster
import de.nova.player.core.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** One provider that returned a usable stream. */
data class FastStartStream(val hoster: Hoster, val stream: Stream)

/** One provider whose check failed. */
data class FastStartFailure(val hoster: Hoster, val error: Throwable)

/** Outcome of checking all providers at the same time. */
data class FastStartOutcome(
    val start: FastStartStream?,
    val failures: List<FastStartFailure>
)

/**
 * Checks the providers of the selected track at the same time and returns the
 * first usable stream. The other checks are cancelled as soon as one works.
 */
object PlaybackFastStart {

    suspend fun check(
        candidates: List<Hoster>,
        resolve: suspend (Hoster) -> Stream
    ): FastStartOutcome = coroutineScope {
        if (candidates.isEmpty()) return@coroutineScope FastStartOutcome(null, emptyList())
        val outcomes = Channel<Attempt>(candidates.size)
        val jobs = candidates.map { hoster ->
            launch {
                val attempt = try {
                    Attempt.Ready(FastStartStream(hoster, resolve(hoster)))
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Attempt.Failed(FastStartFailure(hoster, t))
                }
                outcomes.trySend(attempt)
            }
        }
        val failures = ArrayList<FastStartFailure>()
        try {
            repeat(candidates.size) {
                when (val attempt = outcomes.receive()) {
                    is Attempt.Ready ->
                        return@coroutineScope FastStartOutcome(attempt.start, failures)
                    is Attempt.Failed -> failures.add(attempt.failure)
                }
            }
            FastStartOutcome(null, failures)
        } finally {
            jobs.forEach { it.cancel() }
            outcomes.close()
        }
    }

    private sealed interface Attempt {
        data class Ready(val start: FastStartStream) : Attempt
        data class Failed(val failure: FastStartFailure) : Attempt
    }
}
