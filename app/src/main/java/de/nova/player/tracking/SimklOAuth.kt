package de.nova.player.tracking

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SimklOAuth(
    private val clientId: String,
    private val appName: String = "Nova",
    private val appVersion: String,
    private val now: () -> Long = { System.currentTimeMillis() }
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

    private val base = "https://api.simkl.com"

    private fun headers(): Map<String, String> = mapOf(
        "User-Agent" to "Nova/$appVersion",
        "app-name" to appName,
        "app-version" to appVersion,
        "Accept" to "application/json"
    )

    private suspend fun post(path: String, fields: Map<String, String>): JsonObject {
        val raw = Net.apiPostForm("$base$path", fields, headers())
        return Net.json.parseToJsonElement(raw).jsonObject
    }

    suspend fun startDevice(): DeviceCode {
        val obj = try {
            post(
                "/oauth2/device",
                mapOf("client_id" to clientId, "scope" to "media:read media:write")
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            throw IllegalStateException("Simkl-Anmeldung fehlgeschlagen")
        }
        val deviceCode = obj.str("device_code") ?: fail()
        val userCode = obj.str("user_code") ?: fail()
        val verificationUri = obj.str("verification_uri") ?: fail()
        return DeviceCode(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = verificationUri,
            verificationUriComplete = obj.str("verification_uri_complete"),
            expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 900,
            interval = obj["interval"]?.jsonPrimitive?.intOrNull ?: 5
        )
    }

    suspend fun poll(deviceCode: String, interval: Int): PollResult {
        val obj = try {
            post(
                "/oauth2/token",
                mapOf(
                    "client_id" to clientId,
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                    "device_code" to deviceCode
                )
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: HttpError) {
            val error = errorFromBody(e.body)
            if (error != null) return pollResult(error, interval)
            if (e.code == 400 || e.code == 429) return PollResult.Pending(interval)
            throw IllegalStateException("Simkl-Anmeldung fehlgeschlagen")
        } catch (_: Throwable) {
            throw IllegalStateException("Simkl-Anmeldung fehlgeschlagen")
        }
        val error = obj.str("error")
        if (error != null) return pollResult(error, interval)
        if (obj.str("access_token") != null) return PollResult.Approved(tokens(obj))
        fail()
    }

    suspend fun refresh(refreshToken: String): Tokens {
        val obj = try {
            post(
                "/oauth2/token",
                mapOf(
                    "client_id" to clientId,
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken
                )
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            throw IllegalStateException("Simkl-Token konnte nicht erneuert werden")
        }
        return tokens(obj, refreshToken)
    }

    suspend fun revoke(token: String) {
        try {
            post("/oauth2/revoke", mapOf("client_id" to clientId, "token" to token))
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    private fun tokens(obj: JsonObject, previousRefresh: String = ""): Tokens {
        val access = obj.str("access_token") ?: fail()
        val refresh = obj.str("refresh_token") ?: previousRefresh
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 0
        return Tokens(access, refresh, now() + expiresIn * 1000L)
    }

    private fun pollResult(error: String, interval: Int): PollResult = when (error) {
        "authorization_pending" -> PollResult.Pending(interval)
        "slow_down" -> PollResult.Pending(interval + 5)
        "access_denied" -> PollResult.Denied
        "expired_token" -> PollResult.Expired
        else -> fail()
    }

    private fun errorFromBody(body: String?): String? =
        body?.let { runCatching { Net.json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?.str("error")

    private fun fail(): Nothing = throw IllegalStateException("Simkl-Anmeldung fehlgeschlagen")

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}
