package de.nova.player

import de.nova.player.core.Net
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

class NetHttpsTest {

    @After
    fun tearDown() {
        Net.apiTransport = null
        Net.jsonTransport = null
        Net.apiSendTransport = null
    }

    @Test
    fun plainHttpIsRejectedForAllApiCalls() = runBlocking {
        var reached = false
        Net.apiTransport = { _, _, _ -> reached = true; "{}" }
        Net.jsonTransport = { _, _, _ -> reached = true; "{}" }
        Net.apiSendTransport = { _, _, _, _ -> reached = true; "{}" }

        val text = runCatching {
            Net.apiText("http://api.themoviedb.org/3/search/tv?api_key=secret")
        }.exceptionOrNull()
        assertTrue(text is IOException)
        assertFalse(text?.message.orEmpty().contains("secret"))
        assertTrue(
            runCatching {
                Net.apiPostForm("http://api.simkl.com/oauth2/token", emptyMap())
            }.exceptionOrNull() is IOException
        )
        assertTrue(
            runCatching {
                Net.apiPostJson("http://api.github.com/x", "{}")
            }.exceptionOrNull() is IOException
        )
        assertTrue(
            runCatching {
                Net.apiSend("DELETE", "http://api.myanimelist.net/v2/x")
            }.exceptionOrNull() is IOException
        )
        assertFalse(reached)
    }

    @Test
    fun httpsApiCallsStillReachTheTransport() = runBlocking {
        Net.apiTransport = { url, _, _ -> if (url.startsWith("https://")) "{}" else "falsch" }
        assertEquals("{}", Net.apiText("https://api.themoviedb.org/3/tv/1"))
    }

    @Test
    fun apiClientRejectsInsecureRequestsAndRedirects() {
        val chain = Proxy.newProxyInstance(
            Interceptor.Chain::class.java.classLoader,
            arrayOf(Interceptor.Chain::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "request" -> Request.Builder().url("http://api.themoviedb.org/3/tv/1").build()
                else -> throw AssertionError("Unerwarteter Aufruf: ${method.name}")
            }
        } as Interceptor.Chain
        val interceptor = Net.apiClient.networkInterceptors.single()
        val error = runCatching { interceptor.intercept(chain) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertFalse(error?.message.orEmpty().contains("/tv/1"))
    }

    @Test
    fun malformedApiAddressIsRejected() = runBlocking {
        val error = runCatching { Net.apiText("kein-link") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
