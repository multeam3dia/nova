package de.nova.player.data

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Collects quick file saves and writes only the latest text per key after a
 * short pause. All writes run in order on one daemon thread.
 */
class CoalescingWriter(
    private val delayMs: Long = DEFAULT_DELAY_MS,
    private val write: (key: String, text: String) -> Unit
) {
    private val lock = Any()
    private val pending = LinkedHashMap<String, String>()
    private var scheduled = false
    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "nova-file-writer").apply { isDaemon = true }
        }

    /** Saves [text] for [key] soon, replacing an older value that is not written yet. */
    fun submit(key: String, text: String) {
        synchronized(lock) {
            pending[key] = text
            if (!scheduled) {
                scheduled = true
                executor.schedule({ flush() }, delayMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun flush() {
        val batch: Map<String, String>
        synchronized(lock) {
            batch = LinkedHashMap(pending)
            pending.clear()
            // New saves during the writes schedule the next flush themselves.
            scheduled = false
        }
        for ((key, text) in batch) {
            runCatching { write(key, text) }
        }
    }

    fun close() {
        executor.shutdownNow()
    }

    companion object {
        const val DEFAULT_DELAY_MS = 400L
    }
}
