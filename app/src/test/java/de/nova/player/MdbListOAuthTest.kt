package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.metadata.MdbListOAuth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MdbListOAuthTest {

    @After
    fun tearDown() {
        Net.apiTransport = null
    }

    @Test
    fun deviceFlowStartsAndPollsPendingThenApproved() = runBlocking {
        val forms = mutableListOf<Map<String, String>>()
        var tokenCalls = 0
        Net.apiTransport = { url, _, form ->
            forms += form.orEmpty()
            when {
                url.endsWith("/oauth/device-authorization/") -> """{"device_code":"dev","user_code":"WDJB-MJHT","verification_uri":"https://mdblist.com/oauth/device/","verification_uri_complete":"https://mdblist.com/oauth/device/?user_code=WDJB-MJHT","expires_in":300,"interval":5}"""
                url.endsWith("/oauth/token/") && form?.get("grant_type") == "urn:ietf:params:oauth:grant-type:device_code" -> {
                    tokenCalls++
                    if (tokenCalls == 1) """{"error":"authorization_pending"}"""
                    else """{"access_token":"access","token_type":"Bearer","expires_in":2592000,"refresh_token":"refresh","scope":"write"}"""
                }
                else -> error("unerwartet: $url")
            }
        }
        val oauth = MdbListOAuth("client-id", now = { 1000L })
        val code = oauth.start()
        assertEquals("WDJB-MJHT", code.userCode)
        assertEquals("dev", code.deviceCode)
        assertTrue(oauth.poll(code.deviceCode, code.interval) is MdbListOAuth.PollResult.Pending)
        val approved = oauth.poll(code.deviceCode, code.interval)
        assertTrue(approved is MdbListOAuth.PollResult.Approved)
        val tokens = (approved as MdbListOAuth.PollResult.Approved).tokens
        assertEquals("access", tokens.accessToken)
        assertEquals("refresh", tokens.refreshToken)
        assertEquals(1000L + 2592000_000L, tokens.expiresAt)
        assertEquals("client-id", forms.first()["client_id"])
        assertEquals("write", forms.first()["scope"])
    }

    @Test
    fun deviceFlowHandlesDeniedAndExpired() = runBlocking {
        Net.apiTransport = { url, _, form ->
            when (form?.get("device_code")) {
                "denied" -> """{"error":"access_denied"}"""
                "expired" -> """{"error":"expired_token"}"""
                else -> error("unerwartet: $url")
            }
        }
        val oauth = MdbListOAuth("client-id")
        assertEquals(MdbListOAuth.PollResult.Denied, oauth.poll("denied", 5))
        assertEquals(MdbListOAuth.PollResult.Expired, oauth.poll("expired", 5))
    }

    @Test
    fun deviceFlowReadsHttp400ErrorText() = runBlocking {
        var body = """{"error":"authorization_pending"}"""
        Net.apiTransport = { _, _, _ ->
            throw HttpError(400, "https://api.mdblist.com/oauth/token/", body = body)
        }
        val oauth = MdbListOAuth("client-id")
        assertEquals(MdbListOAuth.PollResult.Pending(5), oauth.poll("dev", 5))
        body = """{"error":"slow_down"}"""
        assertEquals(MdbListOAuth.PollResult.Pending(10), oauth.poll("dev", 5))
        body = """{"error":"access_denied"}"""
        assertEquals(MdbListOAuth.PollResult.Denied, oauth.poll("dev", 5))
        body = """{"error":"expired_token"}"""
        assertEquals(MdbListOAuth.PollResult.Expired, oauth.poll("dev", 5))
    }

    @Test
    fun refreshKeepsOldRefreshWhenResponseOmitsIt() = runBlocking {
        Net.apiTransport = { _, _, _ ->
            """{"access_token":"neu","token_type":"Bearer","expires_in":2592000}"""
        }
        val tokens = MdbListOAuth("client-id", now = { 5000L }).refresh("refresh1")
        assertEquals("neu", tokens.accessToken)
        assertEquals("refresh1", tokens.refreshToken)
        assertEquals(5000L + 2592000_000L, tokens.expiresAt)
    }

    @Test
    fun refreshTokenUsesClientId() = runBlocking {
        var form: Map<String, String> = emptyMap()
        Net.apiTransport = { _, _, f ->
            form = f.orEmpty()
            """{"access_token":"neu","token_type":"Bearer","expires_in":2592000,"refresh_token":"refresh2","scope":"write"}"""
        }
        val tokens = MdbListOAuth("client-id", now = { 5000L }).refresh("refresh1")
        assertEquals("neu", tokens.accessToken)
        assertEquals("refresh2", tokens.refreshToken)
        assertEquals("refresh_token", form["grant_type"])
        assertEquals("refresh1", form["refresh_token"])
        assertEquals("client-id", form["client_id"])
    }
}
