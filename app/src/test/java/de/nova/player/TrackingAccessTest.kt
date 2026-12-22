package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.tracking.MalOAuth
import de.nova.player.tracking.SimklOAuth
import de.nova.player.tracking.StoredTokens
import de.nova.player.tracking.TokenRefresher
import de.nova.player.tracking.TrackerAuth
import de.nova.player.tracking.TrackingAccessPolicy
import de.nova.player.tracking.TrackingAuthManager
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingTokenStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingAccessTest {
    private class FakeStore(
        var tokens: MutableMap<Pair<String, TrackingService>, StoredTokens> = mutableMapOf(),
        var keys: MutableMap<String, String> = mutableMapOf(),
        var metadataMdbListKey: String = "metadata-key",
        var embeddedKey: String = "embedded-key"
    ) : TrackingTokenStore {
        override suspend fun load(profile: String, service: TrackingService) = tokens[profile to service]
        override suspend fun save(profile: String, service: TrackingService, tokens: StoredTokens) {
            this.tokens[profile to service] = tokens
        }
        override suspend fun clear(profile: String, service: TrackingService) {
            tokens.remove(profile to service)
        }
        override suspend fun loadMdbListKey(profile: String) = keys[profile]
        override suspend fun saveMdbListKey(profile: String, key: String) {
            keys[profile] = key
        }
    }

    @After
    fun tearDown() {
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    @Test fun mdbListTrackingNeverUsesMetadataOrEmbeddedKey() {
        assertNull(TrackingAccessPolicy.mdbListKey(null, "metadata-key", "embedded-key"))
        assertNull(TrackingAccessPolicy.mdbListKey("  ", "metadata-key", "embedded-key"))
        assertEquals("own-key", TrackingAccessPolicy.mdbListKey(" own-key ", "metadata-key", "embedded-key"))
    }

    @Test fun authWithoutOwnTrackingCredentialsReturnsNull() = runBlocking {
        val store = FakeStore()
        val manager = TrackingAuthManager(store, emptyMap(), now = { 1_000L })
        assertNull(manager.auth("p", TrackingService.MDBLIST))
        assertNull(manager.auth("p", TrackingService.SIMKL))
        assertNull(manager.auth("p", TrackingService.MAL))
    }

    @Test fun expiredAccessTokenRefreshesOnceAndSaves() = runBlocking {
        val store = FakeStore()
        store.tokens["p" to TrackingService.SIMKL] = StoredTokens("old", "refresh", 1_000L)
        var calls = 0
        val refresher = object : TokenRefresher {
            override suspend fun refresh(refreshToken: String): StoredTokens {
                calls++
                assertEquals("refresh", refreshToken)
                return StoredTokens("new", "refresh2", 100_000L)
            }
        }
        val manager = TrackingAuthManager(store, mapOf(TrackingService.SIMKL to refresher), now = { 5_000L })
        assertEquals(TrackerAuth.Bearer("new"), manager.auth("p", TrackingService.SIMKL))
        assertEquals(1, calls)
        assertEquals("refresh2", store.tokens["p" to TrackingService.SIMKL]?.refreshToken)
    }

    @Test fun validOwnMdbListKeyIsReturned() = runBlocking {
        val store = FakeStore(keys = mutableMapOf("p" to "own-key"))
        val manager = TrackingAuthManager(store, emptyMap(), now = { 1_000L })
        assertEquals(TrackerAuth.MdbListKey("own-key"), manager.auth("p", TrackingService.MDBLIST))
        assertNull(manager.auth("other", TrackingService.MDBLIST))
    }

    @Test fun expiredMdbListBearerFallsBackToOwnKeyWhenRefreshFails() = runBlocking {
        val store = FakeStore(keys = mutableMapOf("p" to "own-key"))
        store.tokens["p" to TrackingService.MDBLIST] = StoredTokens("old", "refresh", 1_000L)
        val failing = object : TokenRefresher {
            override suspend fun refresh(refreshToken: String): StoredTokens = error("kaputt")
        }
        val manager = TrackingAuthManager(
            store,
            mapOf(TrackingService.MDBLIST to failing),
            now = { 5_000L }
        )
        assertEquals(TrackerAuth.MdbListKey("own-key"), manager.auth("p", TrackingService.MDBLIST))
        assertEquals("refresh", store.tokens["p" to TrackingService.MDBLIST]?.refreshToken)
    }

    @Test fun forcedRefreshKeepsTokensOnFailure() = runBlocking {
        val store = FakeStore()
        val original = StoredTokens("old", "refresh", 100_000L)
        store.tokens["p" to TrackingService.MAL] = original
        val failing = object : TokenRefresher {
            override suspend fun refresh(refreshToken: String): StoredTokens = error("kaputt")
        }
        val manager = TrackingAuthManager(store, mapOf(TrackingService.MAL to failing), now = { 5_000L })
        assertNull(manager.refresh("p", TrackingService.MAL))
        assertEquals(original, store.tokens["p" to TrackingService.MAL])
    }

    @Test fun refreshKeepsOldRefreshTokenWhenResponseOmitsIt() = runBlocking {
        val store = FakeStore()
        store.tokens["p" to TrackingService.SIMKL] = StoredTokens("old", "refresh", 1_000L)
        val refresher = object : TokenRefresher {
            override suspend fun refresh(refreshToken: String): StoredTokens =
                StoredTokens("new", "", 100_000L)
        }
        val manager = TrackingAuthManager(store, mapOf(TrackingService.SIMKL to refresher), now = { 5_000L })
        assertEquals(TrackerAuth.Bearer("new"), manager.auth("p", TrackingService.SIMKL))
        assertEquals("refresh", store.tokens["p" to TrackingService.SIMKL]?.refreshToken)
        assertEquals(TrackerAuth.Bearer("new"), manager.refresh("p", TrackingService.SIMKL))
        assertEquals("refresh", store.tokens["p" to TrackingService.SIMKL]?.refreshToken)
    }

    @Test fun oauthRefreshKeepsOldRefreshTokenWhenResponseOmitsIt() = runBlocking {
        Net.apiTransport = { _, _, _ -> """{"access_token":"new","expires_in":60}""" }
        val simkl = SimklOAuth("cid", appVersion = "1.0", now = { 1_000L })
        val simklTokens = simkl.refresh("old-simkl")
        assertEquals("new", simklTokens.accessToken)
        assertEquals("old-simkl", simklTokens.refreshToken)
        assertEquals(61_000L, simklTokens.expiresAt)
        val mal = MalOAuth("cid", "nova://oauth/mal", now = { 1_000L })
        val malTokens = mal.refresh("old-mal")!!
        assertEquals("new", malTokens.accessToken)
        assertEquals("old-mal", malTokens.refreshToken)
        assertEquals(61_000L, malTokens.expiresAt)
    }

    @Test fun simklDeviceFlowUsesOAuth2AndRefresh() = runBlocking {
        val forms = mutableListOf<Map<String, String>>()
        Net.apiTransport = { url, _, form ->
            forms += form.orEmpty()
            when {
                url == "https://api.simkl.com/oauth2/device" ->
                    """{"device_code":"dev","user_code":"ABCD","verification_uri":"https://simkl.com/pin","expires_in":900,"interval":5}"""
                url == "https://api.simkl.com/oauth2/token" && form?.get("grant_type") == "refresh_token" ->
                    """{"access_token":"a2","refresh_token":"r2","expires_in":604800}"""
                else -> error("unerwartet: $url")
            }
        }
        val oauth = SimklOAuth("cid", appVersion = "1.0", now = { 1_000L })
        assertEquals("ABCD", oauth.startDevice().userCode)
        assertEquals("media:read media:write", forms.first()["scope"])
        assertEquals("cid", forms.first()["client_id"])
        val tokens = oauth.refresh("r1")
        assertEquals("a2", tokens.accessToken)
        assertEquals(1_000L + 604_800_000L, tokens.expiresAt)
        assertEquals("cid", forms.last()["client_id"])
        assertEquals("refresh_token", forms.last()["grant_type"])
        assertEquals("r1", forms.last()["refresh_token"])
    }

    @Test fun simklPollHandlesPendingSlowDownDeniedExpiredAndApproved() = runBlocking {
        var reply = """{"error":"authorization_pending"}"""
        Net.apiTransport = { _, _, form ->
            assertEquals("urn:ietf:params:oauth:grant-type:device_code", form?.get("grant_type"))
            assertEquals("dev", form?.get("device_code"))
            reply
        }
        val oauth = SimklOAuth("cid", appVersion = "1.0", now = { 1_000L })
        assertEquals(SimklOAuth.PollResult.Pending(5), oauth.poll("dev", 5))
        reply = """{"error":"slow_down"}"""
        assertEquals(SimklOAuth.PollResult.Pending(10), oauth.poll("dev", 5))
        reply = """{"error":"access_denied"}"""
        assertEquals(SimklOAuth.PollResult.Denied, oauth.poll("dev", 5))
        reply = """{"error":"expired_token"}"""
        assertEquals(SimklOAuth.PollResult.Expired, oauth.poll("dev", 5))
        reply = """{"access_token":"a","refresh_token":"r","expires_in":60}"""
        val approved = oauth.poll("dev", 5) as SimklOAuth.PollResult.Approved
        assertEquals("a", approved.tokens.accessToken)
        assertEquals(61_000L, approved.tokens.expiresAt)
        Net.apiTransport = { _, _, _ -> throw HttpError(400, "https://api.simkl.com/oauth2/token") }
        assertEquals(SimklOAuth.PollResult.Pending(5), oauth.poll("dev", 5))
        var body = """{"error":"authorization_pending"}"""
        Net.apiTransport = { _, _, _ ->
            throw HttpError(400, "https://api.simkl.com/oauth2/token", body = body)
        }
        assertEquals(SimklOAuth.PollResult.Pending(5), oauth.poll("dev", 5))
        body = """{"error":"slow_down"}"""
        assertEquals(SimklOAuth.PollResult.Pending(10), oauth.poll("dev", 5))
        body = """{"error":"access_denied"}"""
        assertEquals(SimklOAuth.PollResult.Denied, oauth.poll("dev", 5))
        body = """{"error":"expired_token"}"""
        assertEquals(SimklOAuth.PollResult.Expired, oauth.poll("dev", 5))
        body = """{"error":"invalid_client"}"""
        assertTrue(
            runCatching { oauth.poll("dev", 5) }.exceptionOrNull() is IllegalStateException
        )
    }

    @Test fun malPkceIsPlainAndStateIsChecked() = runBlocking {
        val oauth = MalOAuth(
            "cid", "nova://oauth/mal", now = { 1_000L },
            newState = { "state-1" }, newVerifier = { "v".repeat(50) }
        )
        val req = oauth.request()
        assertTrue(req.url.contains("code_challenge=${"v".repeat(50)}"))
        assertTrue(req.url.contains("code_challenge_method=plain"))
        assertTrue(req.url.contains("response_type=code"))
        assertTrue(req.url.contains("state=state-1"))
        var form: Map<String, String> = emptyMap()
        Net.apiTransport = { url, _, f ->
            form = f.orEmpty()
            assertEquals("https://myanimelist.net/v1/oauth2/token", url)
            """{"access_token":"ma","refresh_token":"mr","expires_in":3600}"""
        }
        assertNull(oauth.exchange("nova://oauth/mal?code=c&state=wrong", req))
        val tokens = oauth.exchange("nova://oauth/mal?code=c&state=state-1", req)!!
        assertEquals("ma", tokens.accessToken)
        assertEquals("mr", tokens.refreshToken)
        assertEquals(1_000L + 3_600_000L, tokens.expiresAt)
        assertEquals("c", form["code"])
        assertEquals("v".repeat(50), form["code_verifier"])
        assertEquals("cid", form["client_id"])
        assertEquals("authorization_code", form["grant_type"])
        assertEquals("nova://oauth/mal", form["redirect_uri"])
        assertNull(form["client_secret"])
    }

    @Test fun malRawCodeSendsVerifierAndRefreshSendsRefreshToken() = runBlocking {
        val forms = mutableListOf<Map<String, String>>()
        Net.apiTransport = { _, _, f ->
            forms += f.orEmpty()
            """{"access_token":"ma","refresh_token":"mr","expires_in":3600}"""
        }
        val oauth = MalOAuth("cid", "nova://oauth/mal", now = { 1_000L })
        val req = oauth.request()
        assertTrue(req.state.length in 43..128)
        assertTrue(req.verifier.length in 43..128)
        assertEquals("ma", oauth.exchange("raw-code", req)?.accessToken)
        assertEquals("raw-code", forms.first()["code"])
        assertEquals(req.verifier, forms.first()["code_verifier"])
        assertEquals("ma", oauth.refresh("mr")?.accessToken)
        assertEquals("refresh_token", forms.last()["grant_type"])
        assertEquals("mr", forms.last()["refresh_token"])
        assertEquals("cid", forms.last()["client_id"])
    }
}
