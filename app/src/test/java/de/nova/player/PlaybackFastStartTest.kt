package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.core.Stream
import de.nova.player.player.PlaybackFastStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFastStartTest {

    private fun hoster(name: String, track: String = "Deutsch") =
        Hoster(name, track, "url-$name")

    private fun stream(name: String) = Stream("https://cdn/$name.m3u8")

    @Test
    fun fastestUsableStreamWinsAndSlowCheckIsCancelled() = runBlocking {
        val slowCancelled = CompletableDeferred<Unit>()
        val slow = hoster("Filemoon")
        val fast = hoster("VOE")
        val outcome = withTimeout(2_000L) {
            PlaybackFastStart.check(listOf(slow, fast)) { candidate ->
                if (candidate == slow) {
                    try {
                        delay(10_000L)
                    } finally {
                        withContext(NonCancellable) { slowCancelled.complete(Unit) }
                    }
                    error("nicht erreicht")
                }
                delay(20L)
                stream(candidate.name)
            }
        }
        assertEquals("VOE", outcome.start?.hoster?.name)
        assertEquals("https://cdn/VOE.m3u8", outcome.start?.stream?.url)
        assertTrue(outcome.failures.isEmpty())
        withTimeout(1_000L) { slowCancelled.await() }
    }

    @Test
    fun aFailingProviderDoesNotStopTheOthers() = runBlocking {
        val broken = hoster("Filemoon")
        val working = hoster("VOE")
        val outcome = withTimeout(2_000L) {
            PlaybackFastStart.check(listOf(broken, working)) { candidate ->
                if (candidate == broken) throw IllegalStateException("kaputt")
                delay(50L)
                stream(candidate.name)
            }
        }
        assertEquals("VOE", outcome.start?.hoster?.name)
        assertEquals(listOf("Filemoon"), outcome.failures.map { it.hoster.name })
        assertEquals("kaputt", outcome.failures.single().error.message)
    }

    @Test
    fun allFailuresAreKeptWhenNoStreamWorks() = runBlocking {
        val a = hoster("Filemoon")
        val b = hoster("VOE")
        val outcome = withTimeout(2_000L) {
            PlaybackFastStart.check(listOf(a, b)) { candidate ->
                if (candidate == a) throw IllegalStateException("A kaputt")
                throw IllegalStateException("B kaputt")
            }
        }
        assertNull(outcome.start)
        assertEquals(2, outcome.failures.size)
        assertEquals(setOf("Filemoon", "VOE"), outcome.failures.map { it.hoster.name }.toSet())
    }

    @Test
    fun emptyCandidateListGivesNoStart() = runBlocking {
        val outcome = PlaybackFastStart.check(emptyList<Hoster>()) { error("nicht erreicht") }
        assertNull(outcome.start)
        assertTrue(outcome.failures.isEmpty())
    }
}
