package de.nova.player

import de.nova.player.data.CoalescingWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoalescingWriterTest {

    private fun waitUntil(timeoutMs: Long = 2_000L, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Zeitlimit erreicht")
            Thread.sleep(10)
        }
    }

    @Test
    fun quickSavesWriteOnlyTheLastTextPerKey() {
        val lock = Any()
        val seen = LinkedHashMap<String, MutableList<String>>()
        val writer = CoalescingWriter(delayMs = 25L) { key, text ->
            synchronized(lock) { seen.getOrPut(key) { ArrayList() }.add(text) }
        }
        try {
            for (i in 1..5) writer.submit("a", "a$i")
            writer.submit("b", "b1")
            waitUntil {
                synchronized(lock) {
                    seen["a"]?.lastOrNull() == "a5" && seen["b"]?.lastOrNull() == "b1"
                }
            }
            // Give a wrongly planned second flush time to show up.
            Thread.sleep(80)
            synchronized(lock) {
                assertEquals(listOf("a5"), seen["a"])
                assertEquals(listOf("b1"), seen["b"])
            }
        } finally {
            writer.close()
        }
    }

    @Test
    fun savesDuringAWriteAreWrittenAfterwards() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val lock = Any()
        val seen = ArrayList<String>()
        val writer = CoalescingWriter(delayMs = 10L) { key, text ->
            synchronized(lock) { seen.add("$key=$text") }
            if (text == "first") {
                started.countDown()
                release.await(2, TimeUnit.SECONDS)
            } else if (text == "second") {
                done.countDown()
            }
        }
        try {
            writer.submit("k", "first")
            assertTrue(started.await(2, TimeUnit.SECONDS))
            writer.submit("k", "second")
            release.countDown()
            assertTrue(done.await(2, TimeUnit.SECONDS))
            waitUntil { synchronized(lock) { seen.size == 2 } }
            synchronized(lock) {
                assertEquals(listOf("k=first", "k=second"), seen)
            }
        } finally {
            release.countDown()
            writer.close()
        }
    }
}
