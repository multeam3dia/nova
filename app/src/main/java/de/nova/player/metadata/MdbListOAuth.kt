package de.nova.player.metadata

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MdbListOAuth(
    private val clientId: String,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val verificationUriComplete: String?,
        val expiresIn: Int,
        val interval: Int
    )

    data class Tokens(
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Long
    )

    sealed interface PollResult {
        data class Pending(val interval: Int) : PollResult
        data class Approved(val tokens: Tokens) : PollResult
        data object Denied : PollResult
        data object Expired : PollResult
    }

    private val base = "https://api.mdblist.com"

    private suspend fun post(path: String, fields: Map<String, String>): JsonObject {
        val raw = Net.apiPostForm("$base$path", fields)
        return Net.json.parseToJsonElement(raw).jsonObject
    }

    suspend fun start(): DeviceCode {
        val obj = post(
            "/oauth/device-authorization/",
            mapOf("client_id" to clientId, "scope" to "write")
        )
        val deviceCode = obj.str("device_code") ?: error("device_code fehlt")
        val userCode = obj.str("user_code") ?: error("user_code fehlt")
        val verificationUri = obj.str("verification_uri") ?: error("verification_uri fehlt")
        return DeviceCode(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = verificationUri,
            verificationUriComplete = obj.str("verification_uri_complete"),
            expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 300,
            interval = obj["interval"]?.jsonPrimitive?.intOrNull ?: 5
        )
    }

    suspend fun poll(deviceCode: String, interval: Int): PollResult {
        val obj = try {
            post(
                "/oauth/token/",
                mapOf(
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                    "device_code" to deviceCode,
                    "client_id" to clientId
                )
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: HttpError) {
            val error = errorFromBody(e.body)
            if (error != null) return pollResult(error, interval)
            throw e
        }
        val error = obj.str("error")
        if (error != null) return pollResult(error, interval)
        return PollResult.Approved(tokens(obj))
    }

    private fun pollResult(error: String, interval: Int): PollResult = when (error) {
        "authorization_pending" -> PollResult.Pending(interval)
        "slow_down" -> PollResult.Pending(interval + 5)
        "access_denied" -> PollResult.Denied
        "expired_token" -> PollResult.Expired
        else -> error("MDBList-Anmeldung fehlgeschlagen")
    }

    private fun errorFromBody(body: String?): String? =
        body?.let { runCatching { Net.json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?.str("error")

    suspend fun refresh(refreshToken: String): Tokens {
        val obj = post(
            "/oauth/token/",
            mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to refreshToken,
                "client_id" to clientId
            )
        )
        return tokens(obj, refreshToken)
    }

    suspend fun revoke(token: String) {
        try {
            post("/oauth/revoke_token/", mapOf("token" to token, "client_id" to clientId))
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    private fun tokens(obj: JsonObject, previousRefresh: String = ""): Tokens {
        val access = obj.str("access_token") ?: error("access_token fehlt")
        val refresh = obj.str("refresh_token") ?: previousRefresh
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 0
        return Tokens(access, refresh, now() + expiresIn * 1000L)
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}
