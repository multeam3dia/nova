package de.nova.player.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.JavaNetCookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.CookieManager
import java.net.CookiePolicy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * All network access goes through here. The sites answer plain HTTP requests, so
 * no browser engine is needed for the catalog. Only hoster pages need a little
 * JavaScript emulation, and that lives in [de.nova.player.stream.Extractors].
 */
object Net {

    const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val cookies = JavaNetCookieJar(CookieManager(null, CookiePolicy.ACCEPT_ALL))

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookies)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private fun request(url: String, referer: String?): Request =
        Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.6")
            .header("Upgrade-Insecure-Requests", "1")
            .apply { if (referer != null) header("Referer", referer) }
            .build()

    private data class HttpResult(val url: String, val body: String)

    /** Runs one OkHttp call and cancels it when the coroutine is cancelled. */
    private suspend fun execute(request: Request): HttpResult = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            if (cont.isActive) cont.resumeWithException(HttpError(resp.code, request.url.toString()))
                            return
                        }
                        val body = resp.body?.string().orEmpty()
                        if (cont.isActive) cont.resume(HttpResult(resp.request.url.toString(), body))
                    }
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        })
    }

    /** Test seam: a reader can answer server calls from saved pages. */
    var transport: (suspend (String) -> String)? = null

    /** Test seam for API calls with headers and an optional form body. */
    var apiTransport: (suspend (url: String, headers: Map<String, String>, form: Map<String, String>?) -> String)? = null

    /** Test seam for API calls with a JSON request body. */
    var jsonTransport: (suspend (url: String, headers: Map<String, String>, json: String) -> String)? = null

    suspend fun apiText(url: String, headers: Map<String, String> = emptyMap()): String {
        apiTransport?.let { return it(url, headers, null) }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return execute(request).body
    }

    suspend fun apiPostJson(
        url: String,
        json: String,
        headers: Map<String, String> = emptyMap()
    ): String {
        jsonTransport?.let { return it(url, headers, json) }
        val request = Request.Builder()
            .url(url)
            .post(json.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return execute(request).body
    }

    suspend fun apiPostForm(
        url: String,
        fields: Map<String, String>,
        headers: Map<String, String> = emptyMap()
    ): String {
        apiTransport?.let { return it(url, headers, fields) }
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val request = Request.Builder()
            .url(url)
            .post(form)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return execute(request).body
    }

    suspend fun text(url: String, referer: String? = null): String {
        transport?.let { return it(url) }
        return execute(request(url, referer)).body
    }

    suspend fun doc(url: String, referer: String? = null): Document =
        withContext(Dispatchers.IO) { Jsoup.parse(text(url, referer), url) }

    /** Follows the response chain and reports the final URL, which hosters rely on. */
    suspend fun follow(url: String, referer: String? = null): Pair<String, String> {
        transport?.let { return url to it(url) }
        val result = execute(request(url, referer))
        return result.url to result.body
    }

    suspend fun postJson(
        url: String,
        body: String,
        referer: String?,
        csrf: String?,
        xhr: Boolean = true
    ): String {
        transport?.let { return it(url) }
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Content-Type", "application/json")
            .header("Accept-Language", "de-DE,de;q=0.9")
            .apply {
                if (referer != null) header("Referer", referer)
                if (csrf != null) header("X-CSRF-TOKEN", csrf)
                if (xhr) header("X-Requested-With", "XMLHttpRequest")
            }
            .build()
        return execute(request).body
    }

    suspend fun postForm(url: String, fields: Map<String, String>, referer: String?): String {
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val request = Request.Builder()
            .url(url)
            .post(form)
            .header("User-Agent", UA)
            .header("Referer", referer ?: url)
            .build()
        return execute(request).body
    }

    fun absolute(base: String, href: String?): String? {
        if (href.isNullOrBlank()) return null
        val h = unescapeHtml(href.trim())
        return when {
            h.startsWith("http://") || h.startsWith("https://") -> h
            h.startsWith("//") -> "https:$h"
            else -> base.toHttpUrlOrNull()?.resolve(h)?.toString()
                ?: runCatching { java.net.URI(base).resolve(h).toString() }.getOrNull()
        }
    }

    fun unescapeHtml(s: String): String = Jsoup.parse(s).text().ifBlank { s }
}

class HttpError(val code: Int, val url: String) : Exception("Die Seite antwortet mit Fehler $code.")
