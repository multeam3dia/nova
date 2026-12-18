package de.nova.player

import de.nova.player.core.Net
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class NetTimeoutTest {

    @Test
    fun apiCallIsCancelledByCoroutineTimeout() = runBlocking {
        val server = ServerSocket(0)
        Thread {
            runCatching {
                server.accept().use { socket ->
                    socket.getInputStream().read()
                    Thread.sleep(5_000)
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val started = System.currentTimeMillis()
        val result = withTimeoutOrNull(300) {
            Net.apiText("http://127.0.0.1:${server.localPort}/slow")
        }
        val elapsed = System.currentTimeMillis() - started
        assertNull(result)
        assertTrue("Timeout dauerte ${elapsed} ms", elapsed < 3_000)
        runCatching { server.close() }
        Unit
    }
}
