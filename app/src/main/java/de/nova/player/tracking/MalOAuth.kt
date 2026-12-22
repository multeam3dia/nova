package de.nova.player.tracking

import de.nova.player.core.Net
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

data class MalAuthRequest(
    val url: String,
    val state: String,
    val verifier: String
)

class MalOAuth(
    private val clientId: String,
    private val redirectUri: String = "nova://oauth/mal",
    private val now: () -> Long = { System.currentTimeMillis() },
    private val newState: () -> String = { randomUnreserved(43) },
    private val newVerifier: () -> String = { randomUnreserved(64) }
) {
    private val authorizeUrl = "https://myanimelist.net/v1/oauth2/authorize"
    private val tokenUrl = "https://myanimelist.net/v1/oauth2/token"

    fun request(): MalAuthRequest {
        val state = newState()
        val verifier = newVerifier()
        val query = listOf(
            "response_type" to "code",
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "state" to state,
            "code_challenge" to verifier,
            "code_challenge_method" to "plain"
        ).joinToString("&") { (key, value) -> "$key=${encode(value)}" }
        return MalAuthRequest("$authorizeUrl?$query", state, verifier)
    }

    suspend fun exchange(pasted: String, request: MalAuthRequest): StoredTokens? {
        return try {
            val raw = pasted.trim()
            if (raw.isEmpty()) return null
            val code = if (looksLikeRedirect(raw)) {
                val params = queryParams(raw)
                if (params["state"] != request.state) return null
                params["code"]?.takeIf { it.isNotBlank() } ?: return null
            } else {
                raw
            }
            val body = Net.apiPostForm(
                tokenUrl,
                mapOf(
                    "client_id" to clientId,
                    "grant_type" to "authorization_code",
                    "code" to code,
                    "redirect_uri" to redirectUri,
                    "code_verifier" to request.verifier
                )
            )
            parseTokens(body)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun refresh(refreshToken: String): StoredTokens? {
        return try {
            val body = Net.apiPostForm(
                tokenUrl,
                mapOf(
                    "client_id" to clientId,
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken
                )
            )
            parseTokens(body, refreshToken)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    private fun looksLikeRedirect(raw: String): Boolean =
        raw.startsWith(redirectUri) || raw.contains("://") || raw.contains("?")

    private fun queryParams(raw: String): Map<String, String> {
        val query = raw.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return emptyMap()
        return query.split("&")
            .filter { it.isNotEmpty() }
            .associate { part ->
                val key = decode(part.substringBefore('='))
                val value = decode(part.substringAfter('=', ""))
                key to value
            }
    }

    private fun parseTokens(body: String, previousRefresh: String = ""): StoredTokens? {
        val obj = Net.json.parseToJsonElement(body).jsonObject
        val access = obj["access_token"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: return null
        val refresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: previousRefresh
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 0
        return StoredTokens(access, refresh, now() + expiresIn * 1000L)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.toString())

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.toString())
}

private val malRandom = SecureRandom()
private const val UNRESERVED =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

private fun randomUnreserved(length: Int): String {
    val builder = StringBuilder(length)
    repeat(length) {
        builder.append(UNRESERVED[malRandom.nextInt(UNRESERVED.length)])
    }
    return builder.toString()
}
