package de.nova.player.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.JavaNetCookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.Inet4Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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

    const val ACCEPT_LANGUAGE = "de-DE,de;q=0.9,en;q=0.6"

    /** Upper limit for one text response, so a faulty server cannot exhaust the memory. */
    const val MAX_BODY_BYTES = 16L * 1024 * 1024

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val cookies = JavaNetCookieJar(CookieManager(null, CookiePolicy.ACCEPT_ALL))

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookies)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .dns(DnsResolver)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * For long media streams: same DNS, cookies and connection pool, but no
     * total call timeout that would cut a long film or episode in the middle.
     */
    val streamClient: OkHttpClient by lazy {
        client.newBuilder()
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    /**
     * API calls use HTTPS only. A redirect to plain HTTP is also blocked,
     * so tokens and API keys never travel in clear text.
     */
    val apiClient: OkHttpClient = client.newBuilder()
        .addNetworkInterceptor { chain ->
            requireHttps(chain.request().url)
            chain.proceed(chain.request())
        }
        .build()

    /** IPv4 goes first, so a broken IPv6 route cannot block the first connect. */
    internal fun ipv4First(addresses: List<InetAddress>): List<InetAddress> =
        addresses.sortedBy { if (it is Inet4Address) 0 else 1 }

    private fun request(url: String, referer: String?): Request =
        Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Upgrade-Insecure-Requests", "1")
            .apply { if (referer != null) header("Referer", referer) }
            .build()

    private data class HttpResult(val url: String, val body: String)

    /** Extra log lines for network requests: Start, Ende, Dauer und Fehler. */
    @Volatile var onTrace: ((String) -> Unit)? = null

    private fun trace(message: String) {
        onTrace?.let { handler -> runCatching { handler(message) } }
    }

    private val safeTraceHosts = setOf(
        "aniworld.to", "aniworld.cc", "aniworld.io", "anicloud.io", "aniworld.domains",
        "serienstream.to", "serienstream.cx", "s.to", "serien.domains",
        "filmo.to", "filmo.domains",
        "hdfilme.to", "hd-filme.today", "hd-filme.stream",
        "api.themoviedb.org", "api.mdblist.com", "kitsu.io",
        "api.simkl.com", "simkl.com", "api.myanimelist.net", "myanimelist.net",
        "v3.sg.media-imdb.com", "api.graphql.imdb.com", "graphql.anilist.co",
        "raw.githubusercontent.com", "api.github.com"
    )

    /** Host and path for known data sites; other hosts only by name, so no stream token leaks. */
    private fun traceLabel(request: Request): String {
        val host = request.url.host
        val knownSource = host.startsWith("aniworld.") || host.startsWith("anicloud.") ||
            host.startsWith("serienstream.") || host.startsWith("filmo.") || host == "s.to" ||
            host == "hdfilme.to" || host.startsWith("hd-filme.") ||
            host.endsWith(".aniworld.to") || host.endsWith(".serienstream.to") ||
            host.endsWith(".filmo.to")
        val path = if (host in safeTraceHosts || knownSource) request.url.encodedPath else ""
        return "${request.method} $host$path"
    }

    /** Runs one OkHttp call and cancels it when the coroutine is cancelled. */
    private suspend fun execute(
        request: Request,
        http: OkHttpClient = client
    ): HttpResult = suspendCancellableCoroutine { cont ->
        val label = traceLabel(request)
        val startedNs = System.nanoTime()
        fun elapsedMs(): Long = (System.nanoTime() - startedNs) / 1_000_000L
        trace("$label: Start")
        val call = http.newCall(request)
        cont.invokeOnCancellation {
            trace("$label: abgebrochen nach ${elapsedMs()} ms")
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                trace("$label: Fehler ${e.javaClass.simpleName}: ${e.message.orEmpty()} nach ${elapsedMs()} ms")
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        // A redirect can lead to another host, for example a hoster.
                        // Only the host is shown, never a token path.
                        val finalHost = resp.request.url.host
                        val target = if (finalHost != request.url.host) "$label → $finalHost" else label
                        if (!resp.isSuccessful) {
                            trace("$target: HTTP ${resp.code} nach ${elapsedMs()} ms")
                            val retryAfter = parseRetryAfter(resp.header("Retry-After"))
                            val errorBody = runCatching {
                                resp.peekBody(2048L).string()
                            }.getOrNull()
                            if (cont.isActive) cont.resumeWithException(
                                HttpError(resp.code, request.url.toString(), retryAfter, errorBody)
                            )
                            return
                        }
                        val body = resp.body?.let { readTextLimited(it, MAX_BODY_BYTES) }.orEmpty()
                        trace("$target: HTTP ${resp.code} nach ${elapsedMs()} ms")
                        if (cont.isActive) cont.resume(HttpResult(resp.request.url.toString(), body))
                    }
                } catch (t: Throwable) {
                    trace("$label: Fehler ${t.javaClass.simpleName}: ${t.message.orEmpty()} nach ${elapsedMs()} ms")
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        })
    }

    /** Test seam: a reader can answer server calls from saved pages. */
    var transport: (suspend (String) -> String)? = null

    /** Test seam for a followed request with its final URL. */
    var followTransport: (suspend (String) -> Pair<String, String>)? = null

    /** Test seam for redirect lookups without following redirects. */
    var redirectTransport: (suspend (String) -> Pair<Int, String?>)? = null

    /** Test seam for a form POST that follows redirects and returns final URL and body. */
    var formFollowTransport: (suspend (String, Map<String, String>, String?) -> Pair<String, String>)? = null

    /** Test seam for API calls with headers and an optional form body. */
    var apiTransport: (suspend (url: String, headers: Map<String, String>, form: Map<String, String>?) -> String)? = null

    /** Test seam for API calls with a JSON request body. */
    var jsonTransport: (suspend (url: String, headers: Map<String, String>, json: String) -> String)? = null

    /** Test seam for API calls with PUT/POST form or DELETE. */
    var apiSendTransport: (suspend (method: String, url: String, headers: Map<String, String>, form: Map<String, String>?) -> String)? = null

    /** Rejects an API address that is not HTTPS before any request starts. */
    private fun apiUrl(url: String): String {
        val parsed = url.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("API-Adresse ist ungültig.")
        requireHttps(parsed)
        return url
    }

    suspend fun apiSend(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        form: Map<String, String>? = null
    ): String {
        val target = apiUrl(url)
        apiSendTransport?.let { return it(method, target, headers, form) }
        val verb = method.uppercase(Locale.US)
        val body = form?.let { fields ->
            FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        }
        val builder = Request.Builder()
            .url(target)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
        when (verb) {
            "PUT" -> builder.put(body ?: ByteArray(0).toRequestBody(null))
            "POST" -> builder.post(body ?: ByteArray(0).toRequestBody(null))
            "DELETE" -> builder.delete()
            else -> builder.method(verb, body)
        }
        return execute(builder.build(), apiClient).body
    }

    suspend fun apiText(url: String, headers: Map<String, String> = emptyMap()): String {
        val target = apiUrl(url)
        apiTransport?.let { return it(target, headers, null) }
        val request = Request.Builder()
            .url(target)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return execute(request, apiClient).body
    }

    suspend fun apiPostJson(
        url: String,
        json: String,
        headers: Map<String, String> = emptyMap()
    ): String {
        val target = apiUrl(url)
        jsonTransport?.let { return it(target, headers, json) }
        val request = Request.Builder()
            .url(target)
            .post(json.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return execute(request, apiClient).body
    }

    suspend fun apiPostForm(
        url: String,
        fields: Map<String, String>,
        headers: Map<String, String> = emptyMap()
    ): String {
        val target = apiUrl(url)
        apiTransport?.let { return it(target, headers, fields) }
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val request = Request.Builder()
            .url(target)
            .post(form)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return execute(request, apiClient).body
    }

    suspend fun text(
        url: String,
        referer: String? = null,
        timeoutSeconds: Long? = null
    ): String {
        transport?.let { return it(url) }
        val http = if (timeoutSeconds == null) client else client.newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        return execute(request(url, referer), http).body
    }

    /** Runs one GET without following redirects and returns status and Location. */
    suspend fun redirect(
        url: String,
        referer: String?,
        timeoutSeconds: Long
    ): Pair<Int, String?> {
        redirectTransport?.let { return it(url) }
        val http = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        val req = request(url, referer)
        val label = traceLabel(req)
        val startedNs = System.nanoTime()
        fun elapsedMs(): Long = (System.nanoTime() - startedNs) / 1_000_000L
        trace("$label: Start")
        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(req)
            cont.invokeOnCancellation {
                trace("$label: abgebrochen nach ${elapsedMs()} ms")
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    trace("$label: Fehler ${e.javaClass.simpleName}: ${e.message.orEmpty()} nach ${elapsedMs()} ms")
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val location = resp.header("Location")
                        val nextHost = location?.let { req.url.resolve(it)?.host }
                        val suffix = if (nextHost != null) " → $nextHost" else ""
                        trace("$label: HTTP ${resp.code}$suffix nach ${elapsedMs()} ms")
                        if (cont.isActive) cont.resume(resp.code to location)
                    }
                }
            })
        }
    }

    /** Cookie header for saved site cookies of this URL, or empty when none exist. */
    fun cookieHeader(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return ""
        return runCatching {
            cookies.loadForRequest(parsed).joinToString("; ") { "${it.name}=${it.value}" }
        }.getOrDefault("")
    }

    suspend fun doc(url: String, referer: String? = null): Document =
        withContext(Dispatchers.IO) { Jsoup.parse(text(url, referer), url) }

    /** Follows the response chain and reports the final URL, which hosters rely on. */
    suspend fun follow(
        url: String,
        referer: String? = null,
        timeoutSeconds: Long? = null
    ): Pair<String, String> {
        followTransport?.let { return it(url) }
        transport?.let { return url to it(url) }
        val http = if (timeoutSeconds == null) client else client.newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        val result = execute(request(url, referer), http)
        return result.url to result.body
    }

    /**
     * Follows a request while connecting only to the given addresses for
     * [host], so a DNS answer can be checked without a second lookup.
     */
    suspend fun followPinned(
        url: String,
        host: String,
        addresses: List<InetAddress>,
        timeoutSeconds: Long
    ): Pair<String, String> {
        val http = client.newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname.equals(host, ignoreCase = true)) {
                        ipv4First(addresses)
                    } else {
                        client.dns.lookup(hostname)
                    }
            })
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        val result = execute(request(url, null), http)
        return result.url to result.body
    }

    suspend fun postJson(
        url: String,
        body: String,
        referer: String?,
        csrf: String?,
        xhr: Boolean = true,
        timeoutSeconds: Long? = null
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
        val http = if (timeoutSeconds == null) client else client.newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        return execute(request, http).body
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

    /** Posts a form, follows redirects and reports the final URL and page. */
    suspend fun postFormFollow(
        url: String,
        fields: Map<String, String>,
        referer: String?,
        timeoutSeconds: Long? = null
    ): Pair<String, String> {
        formFollowTransport?.let { return it(url, fields, referer) }
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val parsed = url.toHttpUrlOrNull()
        val origin = parsed?.let {
            val port = if (it.port == HttpUrl.defaultPort(it.scheme)) "" else ":${it.port}"
            "${it.scheme}://${it.host}$port"
        }
        val request = Request.Builder()
            .url(url)
            .post(form)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Upgrade-Insecure-Requests", "1")
            .apply {
                if (referer != null) header("Referer", referer)
                if (origin != null) header("Origin", origin)
            }
            .build()
        val http = if (timeoutSeconds == null) client else client.newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        val result = execute(request, http)
        return result.url to result.body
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

    private val HTML_SCRIPT_STYLE = Regex(
        """<(script|style)\b[^>]*>.*?(?:</\1\s*>|$)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HTML_BREAK = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val HTML_BLOCK = Regex(
        """</?(?:p|div|li|ul|ol|h[1-6]|tr|td|th|section|article|blockquote|pre)\b[^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val HTML_TAG = Regex("""<[^>]*>""")
    private val HTML_SPACE = Regex("""\s+""")
    private val HTML_ENTITY =
        Regex("""&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z][a-zA-Z0-9]+);""")

    /**
     * Decodes HTML entities with Jsoup's entity decoder and drops tags and
     * script/style blocks, like Jsoup's text() did, but without parsing a
     * whole document for every link.
     */
    fun unescapeHtml(s: String): String {
        if (s.indexOf('&') < 0 && s.indexOf('<') < 0) return s.trim().ifBlank { s }
        var out = s
        if ('<' in out) {
            out = HTML_SCRIPT_STYLE.replace(out, " ")
            out = HTML_BREAK.replace(out, " ")
            out = HTML_BLOCK.replace(out, " ")
            out = HTML_TAG.replace(out, "")
        }
        if ('&' in out) {
            out = HTML_ENTITY.replace(out) { match ->
                Parser.unescapeEntities(match.value, false)
            }
        }
        out = HTML_SPACE.replace(out, " ").trim()
        return out.ifBlank { s }
    }

    private fun parseRetryAfter(raw: String?): Long? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        value.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
        val date = parseHttpDate(value) ?: return null
        val waitMs = date.time - System.currentTimeMillis()
        return if (waitMs <= 0L) 0L else (waitMs + 999L) / 1000L
    }

    private fun parseHttpDate(raw: String): Date? {
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy"
        )
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US)
                format.timeZone = TimeZone.getTimeZone("GMT")
                format.isLenient = false
                return format.parse(raw)
            } catch (_: Exception) {
                // Try the next HTTP-date form.
            }
        }
        return null
    }
}

/** Reads text with a size limit, so a faulty server cannot exhaust the memory. */
internal fun readTextLimited(body: ResponseBody, limitBytes: Long): String {
    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return String(readBytesLimited(body, limitBytes), charset)
}

/** Reads bytes with a size limit; throws when the response is larger. */
internal fun readBytesLimited(body: ResponseBody, limitBytes: Long): ByteArray {
    val declared = body.contentLength()
    if (declared > limitBytes) throw IOException("Antwort ist zu groß.")
    val out = ByteArrayOutputStream(
        if (declared in 1..limitBytes) declared.toInt() else 16 * 1024
    )
    body.byteStream().use { input ->
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limitBytes) throw IOException("Antwort ist zu groß.")
            out.write(buffer, 0, read)
        }
    }
    return out.toByteArray()
}

/** API calls use HTTPS only, so secrets never travel without encryption. */
internal fun requireHttps(url: HttpUrl) {
    if (!url.isHttps) throw IOException("API-Aufruf nur über HTTPS erlaubt: ${url.host}")
}

class HttpError(
    val code: Int,
    val url: String,
    val retryAfterSeconds: Long? = null,
    /** Short error body for protocol errors. Never show or log it. */
    val body: String? = null
) : Exception("Die Seite antwortet mit Fehler $code.")
