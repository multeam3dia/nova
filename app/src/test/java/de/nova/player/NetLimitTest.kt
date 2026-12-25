package de.nova.player

import de.nova.player.core.readBytesLimited
import de.nova.player.core.readTextLimited
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NetLimitTest {

    @Test
    fun bodyAtLimitIsRead() {
        val body = "1234567890".toResponseBody("text/plain; charset=utf-8".toMediaType())
        assertEquals("1234567890", readTextLimited(body, 10L))
    }

    @Test
    fun bodyAboveLimitIsRejected() {
        val body = "12345678901".toResponseBody("text/plain; charset=utf-8".toMediaType())
        val error = runCatching { readTextLimited(body, 10L) }.exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test
    fun declaredLengthAboveLimitIsRejected() {
        val body = ByteArray(100).toResponseBody("application/octet-stream".toMediaType())
        val error = runCatching { readBytesLimited(body, 99L) }.exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test
    fun bytesAreReadExactly() {
        val data = ByteArray(257) { (it % 251).toByte() }
        val body = data.toResponseBody("application/octet-stream".toMediaType())
        assertArrayEquals(data, readBytesLimited(body, data.size.toLong()))
    }

    @Test
    fun charsetIsRespected() {
        val body = "äöü".toByteArray(Charsets.ISO_8859_1)
            .toResponseBody("text/plain; charset=iso-8859-1".toMediaType())
        assertEquals("äöü", readTextLimited(body, 16L))
    }
}
