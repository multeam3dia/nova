package de.nova.player.source

import de.nova.player.core.DnsIssue
import de.nova.player.core.DnsResolver
import de.nova.player.core.DnsTestResult
import de.nova.player.core.Errors
import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps one working base address per catalog.
 *
 * At app start the current base is checked. If it does not answer or shows a
 * wrong page, the public domain list page is read (including its script
 * bundle, which holds the addresses) and the first working address is used.
 * When a page request fails during use, the known alternatives are tried in
 * the same way. Old links on a known catalog host are rewritten to the active
 * base, so saved titles keep working after a domain change.
 */
object SourceDomains {

    private data class Site(
        val label: String,
        val defaultBase: String,
        val infoUrl: String,
        val known: List<String>,
        val markers: List<String>
    )

    private val sites: Map<SourceId, Site> = mapOf(
        SourceId.ANIWORLD to Site(
            label = "Animequelle",
            defaultBase = "https://aniworld.to",
            infoUrl = "https://aniworld.domains/",
            known = listOf(
                "https://aniworld.to",
                "https://aniworld.cc",
                "https://aniworld.io",
                "https://anicloud.io",
                "http://186.2.175.111"
            ),
            markers = listOf("/anime/", "/genre/", "aniworld", "anicloud")
        ),
        SourceId.SERIENSTREAM to Site(
            label = "Serienquelle",
            defaultBase = "https://serienstream.to",
            infoUrl = "https://serien.domains/",
            known = listOf(
                "https://serienstream.to",
                "https://serienstream.cx",
                "https://s.to",
                "http://186.2.175.5"
            ),
            markers = listOf("/serie/", "/genre/", "serienstream", "s.to")
        ),
        SourceId.FILMO to Site(
            label = "Filmquelle 1",
            defaultBase = "https://filmo.to",
            infoUrl = "https://filmo.domains/",
            known = listOf(
                "https://filmo.to",
                "http://45.10.243.23"
            ),
            markers = listOf("/movies/", "/genres/", "filmo")
        ),
        SourceId.HD_FILME to Site(
            label = "Filmquelle 2",
            defaultBase = "https://hdfilme.to",
            infoUrl = "",
            known = listOf(
                "https://hdfilme.to",
                "https://hd-filme.today",
                "https://hd-filme.stream"
            ),
            markers = listOf("/filme1/", "/api/suche", "hdfilme")
        )
    )

    private data class GatePage(val csrf: String, val altchaUrl: String?, val at: Long)

    private val active = ConcurrentHashMap<SourceId, String>()
    private val gatePages = ConcurrentHashMap<String, GatePage>()
    private val discovered = ConcurrentHashMap<SourceId, List<String>>()
    private val discoveredAt = ConcurrentHashMap<SourceId, Long>()
    private val discoveryAttemptAt = ConcurrentHashMap<SourceId, Long>()
    private val discoveryLocks = ConcurrentHashMap<SourceId, Mutex>()

    @Volatile
    var onTrace: ((String) -> Unit)? = null

    private const val DISCOVERY_TTL_MS = 6L * 60L * 60L * 1000L
    private const val DISCOVERY_RETRY_MS = 2L * 60L * 1000L
    private const val PROBE_TIMEOUT_SECONDS = 15L
    private const val FALLBACK_TIMEOUT_SECONDS = 8L
    private const val INFO_TIMEOUT_SECONDS = 8L
    private const val SCRIPT_TIMEOUT_SECONDS = 8L
    private const val DNS_TEST_TIMEOUT_SECONDS = 8L
    private const val GATE_TTL_MS = 5L * 60L * 1000L
    private const val GATE_CACHE_MAX = 64

    private data class DnsTestTarget(val id: SourceId, val host: String, val url: String)

    /** Test seam: returns final URL and page for a pinned DNS answer. */
    internal var dnsFetch: (suspend (String, String, List<InetAddress>) -> Pair<String, String>)? = null

    private data class CandidateHit<T>(val origin: String, val value: T)

    private val infoHosts = setOf(
        "aniworld.domains", "serien.domains", "filmo.domains"
    )
    private val hdFilmeHosts = setOf("hdfilme.to", "hd-filme.today", "hd-filme.stream")
    private val ignoredHosts = setOf(
        "w3.org", "reactjs.org", "react.dev", "fritz.box",
        "1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4"
    )
    private val brokenMarkers = listOf(
        "domain steht zum verkauf",
        "domain zu verkaufen",
        "domain kaufen",
        "domain for sale",
        "domain is for sale",
        "buy this domain",
        "this domain is parked",
        "domain is parked",
        "parked domain",
        "website is for sale",
        "<title>just a moment",
        "attention required",
        "cf-chl",
        "challenge-platform",
        "checking your browser",
        "enable javascript and cookies to continue"
    )
    private val ipv4 = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
    private val urlPattern = Regex("""https?://[^\s"'<>`\\]+""")
    private val scriptPattern =
        Regex("""<script[^>]+src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val openLinkPattern =
        Regex("""class\s*=\s*["'][^"']*\bopen\b""", RegexOption.IGNORE_CASE)
    private val apiLinkPattern = Regex(""""x"\s*:""")

    private fun site(id: SourceId): Site = sites.getValue(id)

    /** Active base without a trailing slash. */
    fun base(id: SourceId): String = active[id] ?: site(id).defaultBase

    /** Hostnames of the active catalog bases for the DNS test, never raw IPs. */
    fun dnsTestHosts(): List<String> = dnsTestTargets().map { it.host }

    private fun dnsTestTargets(): List<DnsTestTarget> = SourceId.entries.mapNotNull { id ->
        val currentBase = base(id)
        val currentHost = hostOf(currentBase)
        if (currentHost != null && !ipv4.matches(currentHost)) {
            DnsTestTarget(id, currentHost, originOf(currentBase) ?: site(id).defaultBase)
        } else {
            val fallback = site(id).defaultBase
            val fallbackHost = hostOf(fallback) ?: return@mapNotNull null
            DnsTestTarget(id, fallbackHost, fallback)
        }
    }.distinctBy { it.host }

    /**
     * Tests the chosen provider for all sources. A source counts only when its
     * name resolves to a public address and that address serves a real source
     * page, so blocked or fake addresses do not count as success.
     */
    suspend fun testDns(providerId: String): DnsTestResult {
        val targets = dnsTestTargets()
        return DnsResolver.test(providerId, targets.map { it.host }) { host, addresses ->
            val target = targets.firstOrNull { it.host == host }
            target != null && dnsAnswerUsable(target, addresses)
        }
    }

    private suspend fun dnsAnswerUsable(
        target: DnsTestTarget,
        addresses: List<InetAddress>
    ): Boolean {
        val fetch = dnsFetch ?: { url, host, resolved ->
            Net.followPinned(url, host, resolved, DNS_TEST_TIMEOUT_SECONDS)
        }
        val (finalUrl, body) = try {
            fetch(target.url, target.host, addresses)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return false
        }
        val finalHost = hostOf(finalUrl) ?: return false
        return belongs(target.id, finalHost) && !looksBrokenPage(body) &&
            looksValidDnsPage(target.id, body)
    }

    /** A real source page needs a catalog path, not only the source name. */
    private fun looksValidDnsPage(id: SourceId, body: String): Boolean {
        if (!looksValid(id, body)) return false
        val lower = body.lowercase(Locale.ROOT)
        return site(id).markers.filter { it.startsWith("/") }.any { lower.contains(it) }
    }

    /** Path and query of a catalog URL, independent of the host it uses. */
    fun path(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val query = parsed.encodedQuery
        return parsed.encodedPath + if (query == null) "" else "?$query"
    }

    fun isSourceUrl(id: SourceId, url: String): Boolean {
        val host = hostOf(url) ?: return false
        return belongs(id, host)
    }

    /** Rewrites a URL of this catalog onto its active base. */
    fun rewrite(id: SourceId, url: String): String =
        rewriteTo(id, url, base(id), onlySource = true)

    /**
     * Checks the current domain. If it is not usable, the domain list page is
     * read and the first working alternative becomes the base.
     */
    suspend fun checkAtStart(id: SourceId) {
        val current = base(id)
        val probed = probe(id, current)
        if (probed != null) {
            if (!sameOrigin(probed, current)) {
                setBase(id, probed)
                log(id, "Domain per Umleitung aktualisiert")
            } else {
                log(id, "aktuelle Domain ist gültig")
            }
            return
        }
        log(id, "aktuelle Domain ist nicht erreichbar")
        val tried = HashSet<String>()
        originOf(current)?.let { tried.add(it) }
        val working = firstWorkingProbe(id, current, tried, site(id).known)
        if (working != null) {
            setBase(id, working)
            log(id, "gültige Domain aus Domainliste übernommen")
        } else {
            log(id, "keine gültige Alternative gefunden")
        }
    }

    /**
     * Switches to a working alternative when the current base itself does not
     * answer, or when [force] is set (for example after a rejected session).
     * Returns true only when the base really changed.
     */
    suspend fun recover(id: SourceId, force: Boolean = false): Boolean {
        val current = base(id)
        if (!force && probe(id, current) != null) return false
        val tried = HashSet<String>()
        originOf(current)?.let { tried.add(it) }
        val working = firstWorkingProbe(id, current, tried, site(id).known)
            ?: return false
        val before = base(id)
        setBase(id, working)
        if (sameOrigin(before, working)) return false
        log(id, "Alternative Domain ist erreichbar, Domain gewechselt")
        return true
    }

    /** Probes known alternatives while reading the domain list in parallel. */
    private suspend fun firstWorkingProbe(
        id: SourceId,
        current: String,
        tried: MutableSet<String>,
        known: List<String>
    ): String? = coroutineScope {
        val discovery = async(Dispatchers.IO) { discover(id) }

        suspend fun probeFresh(candidates: List<String>): String? {
            val fresh = candidates
                .mapNotNull { originOf(it) }
                .filter { tried.add(it) }
            return firstResult(fresh) { candidate ->
                val result = probe(id, candidate)
                if (result != null && !sameOrigin(result, current)) result else null
            }
        }

        val quick = probeFresh(listOf(current) + known)
        if (quick != null) {
            discovery.cancel()
            quick
        } else {
            val found = try {
                discovery.await()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                emptyList()
            }
            probeFresh(found + listOf(current) + known)
        }
    }

    /** Loads a catalog page. Tries alternatives when the request fails. */
    suspend fun doc(
        id: SourceId,
        url: String,
        referer: String? = null,
        timeoutSeconds: Long? = null
    ): Document =
        html(id, url, referer, timeoutSeconds) { doc -> doc }

    /**
     * Loads a page and evaluates its HTML on a worker thread. Parsing and DOM
     * queries never run on the main thread. [timeoutSeconds] limits one
     * request. Null uses the network defaults.
     */
    suspend fun <T> html(
        id: SourceId,
        url: String,
        referer: String? = null,
        timeoutSeconds: Long? = null,
        evaluate: (Document) -> T
    ): T = withContext(Dispatchers.Default) {
        val (finalUrl, body) = follow(id, url, referer, timeoutSeconds)
        evaluate(Jsoup.parse(body, finalUrl))
    }

    /** Parses [body] and runs [evaluate] on a worker thread. */
    suspend fun <T> evaluateHtml(
        body: String,
        finalUrl: String,
        evaluate: (Document) -> T
    ): T = withContext(Dispatchers.Default) {
        evaluate(Jsoup.parse(body, finalUrl))
    }

    /**
     * Runs a GET with redirects. On a failed request the remaining catalog
     * domains are tried, and a working one becomes the active base.
     */
    suspend fun follow(
        id: SourceId,
        url: String,
        referer: String? = null,
        timeoutSeconds: Long? = null
    ): Pair<String, String> = withContext(Dispatchers.Default) {
        val out = fetchWithFallback(
            id = id,
            url = url,
            referer = referer,
            timeoutSeconds = timeoutSeconds,
            firstResponseOk = { usableFollowResponse(id, url, it.first, it.second, allowBlank = true) },
            candidateOk = { usableFollowResponse(id, url, it.first, it.second, allowBlank = false) },
            finalUrl = { it.first },
            call = { target, ref, timeout -> Net.follow(target, ref, timeout) }
        )
        adoptRedirect(id, out.first)
        out
    }

    /**
     * Follows a hoster redirect such as `/r?t=...`. The redirect leaves the
     * catalog, so a foreign final host counts as success. If the active domain
     * answers with a block or error, another catalog domain is tried with the
     * same path and token and becomes the active base when it works.
     */
    suspend fun followHoster(
        id: SourceId,
        url: String,
        referer: String? = null
    ): Pair<String, String> = withContext(Dispatchers.Default) {
        fetchWithFallback(
            id = id,
            url = url,
            referer = referer,
            timeoutSeconds = null,
            firstResponseOk = { hosterResponseOk(id, it.first, it.second) },
            candidateOk = { hosterResponseOk(id, it.first, it.second) },
            finalUrl = { it.first },
            call = { target, ref, timeout -> followHosterFrom(id, target, ref, timeout) }
        )
    }

    /** Same fallback for a redirect that is only read, for example Vidmoly's target. */
    suspend fun redirectHoster(
        id: SourceId,
        url: String,
        referer: String?,
        timeoutSeconds: Long
    ): Pair<Int, String?> = withContext(Dispatchers.Default) {
        fetchWithFallback(
            id = id,
            url = url,
            referer = referer,
            timeoutSeconds = timeoutSeconds,
            firstResponseOk = { it.first in 200..399 },
            candidateOk = { it.first in 200..399 },
            finalUrl = { null },
            call = { target, ref, timeout ->
                redirectHosterFrom(id, target, ref, timeout ?: timeoutSeconds)
            }
        )
    }

    /**
     * Loads a hoster redirect. The catalog's redirect gate first answers with
     * a small bridge page that hands a token to the page; the page then posts
     * the token back to `/r` with its CSRF token and reaches the hoster. When
     * the page offers an ALTCHA challenge and the service still answers with
     * the bridge, the proof-of-work is solved and posted once. If that also
     * fails, another catalog domain is tried.
     */
    private suspend fun followHosterFrom(
        id: SourceId,
        url: String,
        referer: String?,
        timeoutSeconds: Long?
    ): Pair<String, String> {
        val first = Net.follow(url, referer, timeoutSeconds)
        val step = bridgeStep(id, first.first, first.second) ?: return first
        val gate = referer?.let { pageGate(it, timeoutSeconds) }
            ?: throw IllegalStateException("Seiten-Token fehlt.")
        return postGate(id, url, step, gate, referer, timeoutSeconds)
    }

    /** Resolves a hoster redirect without letting a slow hoster chain block it. */
    private suspend fun redirectHosterFrom(
        id: SourceId,
        url: String,
        referer: String?,
        timeoutSeconds: Long
    ): Pair<Int, String?> {
        val first = Net.redirect(url, referer, timeoutSeconds)
        if (first.first !in 200..299 || first.second != null) return first
        val host = hostOf(url)
        if (host == null || !belongs(id, host)) return first
        val page = Net.follow(url, referer, timeoutSeconds)
        val step = bridgeStep(id, page.first, page.second)
        if (step == null) {
            return if (hostOf(page.first)?.let { !belongs(id, it) } == true) {
                302 to page.first
            } else {
                first
            }
        }
        val gate = referer?.let { pageGate(it, timeoutSeconds) } ?: return 403 to null
        val posted = postGate(id, url, step, gate, referer, timeoutSeconds)
        if (isBridgePage(id, posted.first, posted.second)) return 403 to null
        val finalHost = hostOf(posted.first)
        if (finalHost == null || belongs(id, finalHost)) return 403 to null
        return 302 to posted.first
    }

    /** Returns the bridge token when a page is the catalog's redirect bridge. */
    private fun bridgeStep(id: SourceId, url: String, body: String): String? {
        val host = hostOf(url) ?: return null
        if (!belongs(id, host) || !body.contains("frameBridge") ||
            !body.contains("postMessage")
        ) {
            return null
        }
        val raw = Regex("""var\s+t\s*=\s*["']([^"']+)["']""").find(body)
            ?.groupValues?.get(1) ?: return null
        return Net.unescapeHtml(raw.replace("\\/", "/")).trim().takeIf { it.isNotEmpty() }
    }

    private fun isBridgePage(id: SourceId, url: String, body: String): Boolean =
        bridgeStep(id, url, body) != null

    private fun postAction(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val port = if (parsed.port == HttpUrl.defaultPort(parsed.scheme)) "" else ":${parsed.port}"
        return "${parsed.scheme}://${parsed.host}$port${parsed.encodedPath}"
    }

    private suspend fun postGate(
        id: SourceId,
        url: String,
        step: String,
        gate: GatePage,
        referer: String?,
        timeoutSeconds: Long?
    ): Pair<String, String> {
        val fields = mapOf("_token" to gate.csrf, "t" to step)
        val posted = Net.postFormFollow(postAction(url), fields, referer, timeoutSeconds)
        if (!isBridgePage(id, posted.first, posted.second)) return posted
        val challengeUrl = gate.altchaUrl ?: return posted
        val solution = altchaSolution(challengeUrl, referer, timeoutSeconds) ?: return posted
        return Net.postFormFollow(
            postAction(url),
            fields + ("altcha" to solution),
            referer,
            timeoutSeconds
        )
    }

    private suspend fun altchaSolution(
        challengeUrl: String,
        referer: String?,
        timeoutSeconds: Long?
    ): String? {
        val body = try {
            Net.text(challengeUrl, referer, timeoutSeconds ?: 10L)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return null
        }
        return AltchaSolver.solveJson(body)
    }

    private suspend fun pageGate(pageUrl: String, timeoutSeconds: Long? = null): GatePage? {
        val now = System.currentTimeMillis()
        gatePages[pageUrl]?.takeIf { now - it.at < GATE_TTL_MS }?.let { return it }
        val (finalUrl, body) = try {
            Net.follow(pageUrl, null, timeoutSeconds)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return null
        }
        val doc = Jsoup.parse(body, finalUrl)
        val token = doc.selectFirst("meta[name=csrf-token]")?.attr("content")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: doc.selectFirst("input[name=_token]")?.attr("value")?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: return null
        val root = doc.selectFirst("#episode-redirect-gate-root")
        val tier = root?.attr("data-redirect-gate-tier").orEmpty().lowercase(Locale.ROOT)
        val rawAltcha = root?.attr("data-altcha-challenge-url").orEmpty().trim()
        val altchaUrl = if ("altcha" in tier.split('_')) {
            Net.absolute(finalUrl, rawAltcha)?.takeIf { it.startsWith("https://") }
        } else {
            null
        }
        return GatePage(token, altchaUrl, now).also {
            if (gatePages.size >= GATE_CACHE_MAX) gatePages.clear()
            gatePages[pageUrl] = it
        }
    }

    private fun hosterResponseOk(id: SourceId, finalUrl: String, body: String): Boolean {
        if (body.isBlank() || looksDdosChallenge(body)) return false
        val host = hostOf(finalUrl) ?: return false
        return !belongs(id, host)
    }

    private fun looksDdosChallenge(body: String): Boolean {
        val lower = body.lowercase(Locale.ROOT)
        return lower.contains("<title>ddos-guard</title>") ||
            lower.contains("/.well-known/ddos-guard/")
    }

    /** POST with a JSON body, with the same alternative-domain fallback. */
    suspend fun postJson(
        id: SourceId,
        url: String,
        body: String,
        referer: String?,
        csrf: String?,
        xhr: Boolean = true
    ): String = withContext(Dispatchers.Default) {
        fetchWithFallback(
            id = id,
            url = url,
            referer = referer,
            timeoutSeconds = null,
            firstResponseOk = { !looksBrokenPage(it) },
            candidateOk = { apiLinkPattern.containsMatchIn(it) },
            finalUrl = { null },
            call = { target, ref, timeout -> Net.postJson(target, body, ref, csrf, xhr, timeout) }
        )
    }

    private suspend fun <T> fetchWithFallback(
        id: SourceId,
        url: String,
        referer: String?,
        timeoutSeconds: Long?,
        firstResponseOk: (T) -> Boolean,
        candidateOk: (T) -> Boolean,
        finalUrl: (T) -> String?,
        call: suspend (String, String?, Long?) -> T
    ): T {
        if (!isSourceUrl(id, url)) return call(url, referer, timeoutSeconds)
        val firstBase = base(id)
        val firstUrl = rewriteTo(id, url, firstBase, onlySource = true)
        val firstReferer = referer?.let { rewriteTo(id, it, firstBase, onlySource = true) }
        try {
            val out = call(firstUrl, firstReferer, timeoutSeconds)
            if (!firstResponseOk(out)) throw HttpError(503, firstUrl)
            return out
        } catch (c: CancellationException) {
            throw c
        } catch (first: Throwable) {
            val tried = HashSet<String>()
            originOf(firstUrl)?.let { tried.add(it) }
            val timeout = timeoutSeconds ?: FALLBACK_TIMEOUT_SECONDS
            val sawDns = AtomicBoolean(false)
            val sawBlocked = AtomicBoolean(false)
            val sawOther = AtomicBoolean(false)

            fun noteFailure(t: Throwable) {
                when {
                    Errors.isDnsProblem(t) -> sawDns.set(true)
                    t is HttpError && t.code in setOf(403, 451, 503) -> sawBlocked.set(true)
                    else -> sawOther.set(true)
                }
            }
            noteFailure(first)

            suspend fun findWorking(candidates: List<String>): CandidateHit<T>? {
                val fresh = candidates
                    .mapNotNull { originOf(it) }
                    .filter { tried.add(it) }
                return firstResult(fresh) { candidate ->
                    val candidateUrl = rewriteTo(id, url, candidate, onlySource = false)
                    val candidateReferer = referer?.let {
                        rewriteTo(id, it, candidate, onlySource = false)
                    }
                    val out = try {
                        call(candidateUrl, candidateReferer, timeout)
                    } catch (t: Throwable) {
                        noteFailure(t)
                        throw t
                    }
                    if (candidateOk(out)) {
                        CandidateHit(candidate, out)
                    } else {
                        sawBlocked.set(true)
                        null
                    }
                }
            }

            val hit = coroutineScope {
                // The domain list may be slow or dead. Known alternatives are
                // tested at the same time, so they do not wait for it.
                val discovery = async(Dispatchers.IO) { discover(id) }
                val known = (listOf(base(id)) + site(id).known)
                    .distinctBy { hostOf(it).orEmpty() }
                val quick = findWorking(known)
                if (quick != null) {
                    discovery.cancel()
                    quick
                } else {
                    val found = try {
                        discovery.await()
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        emptyList()
                    }
                    val more = (found + listOf(base(id)) + site(id).known)
                        .distinctBy { hostOf(it).orEmpty() }
                    findWorking(more)
                }
            }
            if (hit != null) {
                switchTo(id, hit.origin, finalUrl(hit.value))
                return hit.value
            }
            val dnsSuspect = sawDns.get() || (sawBlocked.get() && !sawOther.get())
            if (dnsSuspect && DnsIssue.report()) log(id, "DNS-Problem erkannt")
            throw first
        }
    }

    /** Runs all actions at once and returns the first non-null result. */
    private suspend fun <I, O : Any> firstResult(
        items: List<I>,
        action: suspend (I) -> O?
    ): O? = coroutineScope {
        if (items.isEmpty()) return@coroutineScope null
        val results = Channel<O?>(Channel.UNLIMITED)
        val jobs = items.map { item ->
            launch {
                val result = try {
                    action(item)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    null
                }
                results.trySend(result)
            }
        }
        repeat(jobs.size) {
            val result = results.receive()
            if (result != null) {
                jobs.forEach { it.cancel() }
                return@coroutineScope result
            }
        }
        null
    }

    private suspend fun alternatives(id: SourceId): List<String> {
        val current = base(id)
        return (discover(id) + site(id).known)
            .distinctBy { hostOf(it).orEmpty() }
            .filter { !sameOrigin(it, current) }
    }

    private suspend fun probe(id: SourceId, origin: String): String? = try {
        val url = origin.trimEnd('/') + "/"
        val (finalUrl, body) = Net.follow(url, null, PROBE_TIMEOUT_SECONDS)
        val host = hostOf(finalUrl)
        if (host == null || !belongs(id, host) || !looksValid(id, body) ||
            looksBrokenPage(body)
        ) {
            null
        } else {
            originOf(finalUrl)
        }
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        null
    }

    private suspend fun discover(id: SourceId): List<String> {
        val now = System.currentTimeMillis()
        val cached = discovered[id]
        val cachedAt = discoveredAt[id] ?: 0L
        if (cached != null && now - cachedAt < DISCOVERY_TTL_MS) return cached
        if (cached == null) {
            val attempted = discoveryAttemptAt[id]
            if (attempted != null && now - attempted < DISCOVERY_RETRY_MS) return emptyList()
        }
        val lock = discoveryLocks.getOrPut(id) { Mutex() }
        return lock.withLock {
            val innerNow = System.currentTimeMillis()
            val again = discovered[id]
            val againAt = discoveredAt[id] ?: 0L
            if (again != null && innerNow - againAt < DISCOVERY_TTL_MS) return@withLock again
            if (again == null) {
                val attempted = discoveryAttemptAt[id]
                if (attempted != null && innerNow - attempted < DISCOVERY_RETRY_MS) {
                    return@withLock emptyList()
                }
            }
            val found = fetchFromInfo(id)
            discoveryAttemptAt[id] = System.currentTimeMillis()
            if (found.isNotEmpty()) {
                discovered[id] = found
                discoveredAt[id] = innerNow
            }
            found
        }
    }

    private suspend fun fetchFromInfo(id: SourceId): List<String> {
        val info = site(id)
        if (info.infoUrl.isBlank()) return emptyList()
        val html = infoText(info.infoUrl, INFO_TIMEOUT_SECONDS).orEmpty()
        if (html.isBlank()) return emptyList()
        val text = StringBuilder(html)
        val scripts = scriptPattern.findAll(html)
            .mapNotNull { Net.absolute(info.infoUrl, it.groupValues[1]) }
            .take(4)
            .toList()
        val parts = coroutineScope {
            scripts.map { script ->
                async(Dispatchers.IO) { infoText(script, SCRIPT_TIMEOUT_SECONDS) }
            }.awaitAll()
        }
        for (js in parts) {
            if (js != null) text.append('\n').append(js)
        }
        return parseOrigins(id, text.toString())
    }

    private suspend fun infoText(url: String, timeoutSeconds: Long): String? = try {
        Net.text(url, null, timeoutSeconds)
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        null
    }

    /** Extracts catalog origins from the info page and its script bundle. */
    internal fun parseOrigins(id: SourceId, text: String): List<String> {
        val found = LinkedHashMap<String, String>()
        for (match in urlPattern.findAll(text)) {
            val raw = match.value.trimEnd('.', ',', ';', ')', ']', '}', '\'')
            val parsed = raw.toHttpUrlOrNull() ?: continue
            val host = parsed.host.lowercase(Locale.ROOT).removePrefix("www.")
            if (!familyHost(id, host)) continue
            val origin = originOf(raw) ?: continue
            val old = found[host]
            if (old == null || (origin.startsWith("https://") && !old.startsWith("https://"))) {
                found[host] = origin
            }
        }
        return found.values.sortedBy { if (it.startsWith("https://")) 0 else 1 }
    }

    private fun familyHost(id: SourceId, host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).removePrefix("www.")
        if (h in infoHosts || h.endsWith(".domains") || h in ignoredHosts) return false
        if (ipv4.matches(h)) return true
        return when (id) {
            SourceId.ANIWORLD -> h.startsWith("aniworld.") || h.startsWith("anicloud.")
            SourceId.SERIENSTREAM -> h == "s.to" || h.startsWith("serienstream.")
            SourceId.FILMO -> h.startsWith("filmo.")
            SourceId.HD_FILME -> h in hdFilmeHosts
        }
    }

    private fun belongs(id: SourceId, host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).removePrefix("www.")
        if (h in infoHosts || h.endsWith(".domains")) return false
        if (site(id).known.any { hostOf(it) == h }) return true
        if (discovered[id].orEmpty().any { hostOf(it) == h }) return true
        return when (id) {
            SourceId.ANIWORLD -> h.startsWith("aniworld.") || h.startsWith("anicloud.")
            SourceId.SERIENSTREAM -> h == "s.to" || h.startsWith("serienstream.")
            SourceId.FILMO -> h.startsWith("filmo.")
            SourceId.HD_FILME -> h in hdFilmeHosts
        }
    }

    private fun looksValid(id: SourceId, body: String): Boolean {
        if (body.length < 20) return false
        val lower = body.lowercase(Locale.ROOT)
        return site(id).markers.any { lower.contains(it) }
    }

    private fun looksBrokenPage(body: String): Boolean {
        val lower = body.lowercase(Locale.ROOT)
        return brokenMarkers.any { lower.contains(it) }
    }

    private fun usableFollowResponse(
        id: SourceId,
        requestUrl: String,
        finalUrl: String,
        body: String,
        allowBlank: Boolean
    ): Boolean {
        if (looksBrokenPage(body)) return false
        val intermediate = isIntermediatePath(requestUrl)
        val finalHost = hostOf(finalUrl)
        if (finalHost == null || !belongs(id, finalHost)) {
            return intermediate && body.isNotBlank()
        }
        if (body.isBlank()) return allowBlank
        if (intermediate || openLinkPattern.containsMatchIn(body)) return true
        val trimmed = body.trimStart().lowercase(Locale.ROOT)
        val fullPage = trimmed.startsWith("<!doctype") || trimmed.startsWith("<html")
        return !fullPage || looksValid(id, body)
    }

    /** Filmo's /n/ endpoint can redirect to an external player or open-link page. */
    private fun isIntermediatePath(url: String): Boolean =
        url.toHttpUrlOrNull()?.encodedPath?.startsWith("/n/") == true

    private fun adoptRedirect(id: SourceId, finalUrl: String) {
        val host = hostOf(finalUrl) ?: return
        if (!belongs(id, host)) return
        val origin = originOf(finalUrl) ?: return
        if (sameOrigin(origin, base(id))) return
        setBase(id, origin)
        log(id, "Domain per Umleitung aktualisiert")
    }

    private fun switchTo(id: SourceId, candidate: String, finalUrl: String?) {
        val finalHost = finalUrl?.let { hostOf(it) }
        val origin = if (finalUrl != null && finalHost != null && belongs(id, finalHost)) {
            originOf(finalUrl) ?: candidate
        } else {
            candidate
        }
        val before = base(id)
        setBase(id, origin)
        if (!sameOrigin(origin, before)) {
            log(id, "Alternative Domain ist erreichbar, Domain gewechselt")
        }
    }

    private fun setBase(id: SourceId, origin: String) {
        val normalized = originOf(origin) ?: origin.trimEnd('/')
        synchronized(this) {
            if (!sameOrigin(normalized, base(id))) active[id] = normalized
        }
    }

    private fun rewriteTo(id: SourceId, url: String, origin: String, onlySource: Boolean): String {
        if (onlySource && !isSourceUrl(id, url)) return url
        val parsed = url.toHttpUrlOrNull() ?: return url
        val path = parsed.encodedPath
        val query = parsed.encodedQuery?.let { "?$it" }.orEmpty()
        val fragment = parsed.encodedFragment?.let { "#$it" }.orEmpty()
        return origin.trimEnd('/') + path + query + fragment
    }

    private fun hostOf(url: String): String? =
        url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT)?.removePrefix("www.")

    private fun originOf(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val port = if (parsed.port == HttpUrl.defaultPort(parsed.scheme)) "" else ":${parsed.port}"
        val host = parsed.host.lowercase(Locale.ROOT).removePrefix("www.")
        return "${parsed.scheme}://$host$port"
    }

    private fun sameOrigin(first: String, second: String): Boolean =
        originOf(first) != null && originOf(first) == originOf(second)

    private fun log(id: SourceId, message: String) {
        val line = "${site(id).label}: $message"
        onTrace?.let { handler -> runCatching { handler(line) } }
    }

    internal fun resetForTests() {
        active.clear()
        gatePages.clear()
        discovered.clear()
        discoveredAt.clear()
        discoveryAttemptAt.clear()
        discoveryLocks.clear()
        onTrace = null
        dnsFetch = null
    }
}
