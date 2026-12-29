package de.nova.player

import de.nova.player.core.DnsIssue
import de.nova.player.core.DnsResolver
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.source.AniworldSource
import de.nova.player.source.FilmoSource
import de.nova.player.source.SerienstreamSource
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class SourceDomainsTest {

    @Before
    fun setUp() {
        SourceDomains.resetForTests()
        DnsResolver.resetForTests()
        DnsIssue.resetForTests()
        Net.transport = null
        Net.followTransport = null
    }

    @After
    fun tearDown() {
        SourceDomains.resetForTests()
        DnsResolver.resetForTests()
        DnsIssue.resetForTests()
        Net.transport = null
        Net.followTransport = null
    }

    private fun validHome(path: String): String =
        """<html><body><a href="/$path/x"><img alt="X" src="https://x/a.jpg"></a></body></html>"""

    @Test
    fun startupCheckKeepsWorkingDomain() = runBlocking {
        val logs = ArrayList<String>()
        SourceDomains.onTrace = { logs += it }
        Net.transport = { url ->
            when (url) {
                "https://aniworld.to/" -> validHome("anime")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        SourceDomains.checkAtStart(SourceId.ANIWORLD)
        assertEquals("https://aniworld.to", SourceDomains.base(SourceId.ANIWORLD))
        assertTrue(logs.any { it == "Animequelle: aktuelle Domain ist gültig" })
    }

    @Test
    fun startupCheckReadsDomainListWhenCurrentFails() = runBlocking {
        val logs = ArrayList<String>()
        SourceDomains.onTrace = { logs += it }
        Net.transport = { url ->
            when (url) {
                "https://aniworld.to/" -> throw UnknownHostException("down")
                "https://aniworld.domains/" ->
                    """<html><head><script type="module" src="/assets/app.js"></script></head></html>"""
                "https://aniworld.domains/assets/app.js" ->
                    """const u=["https://aniworld.to","https://aniworld.cc","https://react.dev/errors","https://aniworld.domains/"];"""
                "https://aniworld.cc/" -> validHome("anime")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        SourceDomains.checkAtStart(SourceId.ANIWORLD)
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
        assertEquals("https://aniworld.cc", AniworldSource().base)
        assertTrue(logs.any { it == "Animequelle: gültige Domain aus Domainliste übernommen" })
        assertTrue(
            "site name leaked in logs: $logs",
            logs.none {
                it.contains("aniworld", true) || it.contains("serienstream", true) ||
                    it.contains("filmo", true)
            }
        )
    }

    @Test
    fun startupCheckUsesAlternativeForSeries() = runBlocking {
        Net.transport = { url ->
            when (url) {
                "https://serienstream.to/" -> throw UnknownHostException("down")
                "https://serien.domains/" ->
                    """<script src="/assets/index.js"></script>"""
                "https://serien.domains/assets/index.js" ->
                    """const a="https://serienstream.to";const b="https://serienstream.cx";"""
                "https://serienstream.cx/" -> validHome("serie")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        SourceDomains.checkAtStart(SourceId.SERIENSTREAM)
        assertEquals("https://serienstream.cx", SourceDomains.base(SourceId.SERIENSTREAM))
        assertEquals("https://serienstream.cx", SerienstreamSource().base)
    }

    @Test
    fun domainListParsingFindsAlternativesAndSkipsInfoPages() {
        val text = """
            https://aniworld.to/a https://aniworld.cc/b https://aniworld.domains/
            https://reactjs.org/docs https://serienstream.to/x http://186.2.175.111/probe
        """.trimIndent()
        assertEquals(
            listOf("https://aniworld.to", "https://aniworld.cc", "http://186.2.175.111"),
            SourceDomains.parseOrigins(SourceId.ANIWORLD, text)
        )
        val video = """https://filmo.to/ https://filmo.domains/ http://45.10.243.23/x"""
        assertEquals(
            listOf("https://filmo.to", "http://45.10.243.23"),
            SourceDomains.parseOrigins(SourceId.FILMO, video)
        )
    }

    @Test
    fun wrongHtmlPageWithHttp200SwitchesToAlternative() = runBlocking {
        Net.transport = { url ->
            when (url) {
                "https://aniworld.to/suche?term=dark" ->
                    "<html><body><h1>Falsche Seite ohne Inhalte</h1></body></html>"
                "https://aniworld.domains/" -> throw UnknownHostException("down")
                "https://aniworld.cc/suche?term=dark" ->
                    """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val cards = AniworldSource().search("dark")
        assertEquals(listOf("https://aniworld.cc/anime/dark"), cards.map { it.url })
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun foreignRedirectIsNotAcceptedAsSourcePage() = runBlocking {
        Net.transport = { throw UnknownHostException("down") }
        Net.followTransport = { url ->
            when (url) {
                "https://aniworld.to/suche?term=dark" ->
                    "https://parked.example/landing" to
                        "<html><body><a href=\"/anime/dark\">Fremd</a></body></html>"
                "https://aniworld.cc/suche?term=dark" ->
                    "https://aniworld.cc/suche?term=dark" to
                        """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val cards = AniworldSource().search("dark")
        assertEquals(listOf("https://aniworld.cc/anime/dark"), cards.map { it.url })
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun parkedPageWithHttp200SwitchesToAlternative() = runBlocking {
        Net.transport = { url ->
            when (url) {
                "https://aniworld.to/suche?term=dark" ->
                    "<html><body>Diese Domain steht zum Verkauf und hat keine Inhalte.</body></html>"
                "https://aniworld.domains/" -> throw UnknownHostException("down")
                "https://aniworld.cc/suche?term=dark" ->
                    """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val cards = AniworldSource().search("dark")
        assertEquals(listOf("https://aniworld.cc/anime/dark"), cards.map { it.url })
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun failedRequestRetriesNewBaseAfterConcurrentSwitch() = runBlocking {
        var switched = false
        Net.transport = { url ->
            when (url) {
                "https://aniworld.to/suche?term=dark" -> {
                    if (!switched) {
                        switched = true
                        SourceDomains.checkAtStart(SourceId.ANIWORLD)
                    }
                    throw UnknownHostException("down")
                }
                "https://aniworld.to/" -> throw UnknownHostException("down")
                "https://aniworld.domains/" -> throw UnknownHostException("down")
                "https://aniworld.cc/" -> validHome("anime")
                "https://aniworld.cc/suche?term=dark" ->
                    """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val cards = AniworldSource().search("dark")
        assertEquals(listOf("https://aniworld.cc/anime/dark"), cards.map { it.url })
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun requestFailureSwitchesToAlternativeAndRewritesLinks() = runBlocking {
        // Parallel domain probes call the transport at the same time.
        val seen = Collections.synchronizedList(ArrayList<String>())
        Net.transport = { url ->
            seen += url
            when (url) {
                "https://aniworld.to/suche?term=dark" -> throw UnknownHostException("down")
                "https://aniworld.domains/" -> throw UnknownHostException("down")
                "https://aniworld.cc/suche?term=dark" ->
                    """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val cards = AniworldSource().search("dark")
        assertEquals(listOf("https://aniworld.cc/anime/dark"), cards.map { it.url })
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
        assertTrue(seen.contains("https://aniworld.cc/suche?term=dark"))
        assertFalse(DnsIssue.visible.value)
    }

    @Test
    fun dnsFailureOnAllDomainsReportsDnsIssue() = runBlocking {
        val logs = ArrayList<String>()
        SourceDomains.onTrace = { logs += it }
        Net.transport = { throw UnknownHostException("no dns") }
        runCatching { AniworldSource().search("dark") }
        assertTrue(DnsIssue.visible.value)
        assertTrue(logs.any { it == "Animequelle: DNS-Problem erkannt" })
    }

    @Test
    fun otherFailureDoesNotReportDnsIssue() = runBlocking {
        Net.transport = { throw IllegalStateException("broken") }
        runCatching { AniworldSource().search("dark") }
        assertFalse(DnsIssue.visible.value)
    }

    @Test
    fun blockedPagesOnAllDomainsReportDnsIssue() = runBlocking {
        Net.transport = { "<html><body><h1>Diese Seite ist gesperrt.</h1></body></html>" }
        runCatching { AniworldSource().search("dark") }
        assertTrue(DnsIssue.visible.value)
    }

    @Test
    fun timeoutsOnAllDomainsDoNotReportDnsIssue() = runBlocking {
        Net.transport = { throw java.net.SocketTimeoutException("timeout") }
        runCatching { AniworldSource().search("dark") }
        assertFalse(DnsIssue.visible.value)
    }

    @Test
    fun dnsTestHostsUseDomainNames() {
        val hosts = SourceDomains.dnsTestHosts()
        assertEquals(4, hosts.size)
        assertTrue(hosts.all { !it.matches(Regex("""\d{1,3}(?:\.\d{1,3}){3}""")) })
    }

    private fun publicIp(): InetAddress =
        InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))

    @Test
    fun dnsTestCountsUsableSourcePages() = runBlocking {
        DnsResolver.testLookupOverride = { _, _ -> listOf(publicIp()) }
        SourceDomains.dnsFetch = { url, _, _ ->
            val body = when {
                url.contains("aniworld") -> validHome("anime")
                url.contains("serien") || url.contains("s.to") -> validHome("serie")
                url.contains("hdfilme") || url.contains("hd-filme") -> validHome("filme1")
                else -> validHome("movies")
            }
            url to body
        }
        val result = SourceDomains.testDns("system")
        assertEquals(4, result.usable)
        assertTrue(result.allUsable)
    }

    @Test
    fun dnsTestRejectsWrongOrBlockedPages() = runBlocking {
        DnsResolver.testLookupOverride = { _, _ -> listOf(publicIp()) }
        SourceDomains.dnsFetch = { url, _, _ ->
            url to "<html><body><h1>Diese Seite ist gesperrt.</h1></body></html>"
        }
        val result = SourceDomains.testDns("system")
        assertEquals(0, result.usable)
        assertFalse(result.allUsable)
    }

    @Test
    fun dnsTestRejectsBlockPageThatNamesTheSource() = runBlocking {
        DnsResolver.testLookupOverride = { _, _ -> listOf(publicIp()) }
        SourceDomains.dnsFetch = { url, _, _ ->
            url to "<html><head><title>Aniworld, Serienstream, Filmo, Hdfilme gesperrt</title></head>" +
                "<body>Diese Seite wurde gesperrt: aniworld serienstream s.to filmo hdfilme hd-filme.</body></html>"
        }
        val result = SourceDomains.testDns("system")
        assertEquals(0, result.usable)
        assertFalse(result.allUsable)
    }

    @Test
    fun dnsTestRejectsSinkholeAndPrivateAddressesWithoutPageFetch() = runBlocking {
        DnsResolver.testLookupOverride = { _, _ ->
            listOf(
                InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)),
                InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5))
            )
        }
        var fetched = false
        SourceDomains.dnsFetch = { url, _, _ ->
            fetched = true
            url to validHome("anime")
        }
        val result = SourceDomains.testDns("system")
        assertEquals(0, result.usable)
        assertFalse(fetched)
        assertFalse(result.allUsable)
    }

    @Test
    fun oldLinksAreRewrittenAfterDomainSwitch() = runBlocking {
        Net.followTransport = { url ->
            when (url) {
                "https://aniworld.to/" -> "https://aniworld.cc/" to validHome("anime")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        SourceDomains.checkAtStart(SourceId.ANIWORLD)
        assertEquals("https://aniworld.cc", SourceDomains.base(SourceId.ANIWORLD))
        Net.followTransport = null
        Net.transport = { url ->
            when (url) {
                "https://aniworld.cc/anime/x" ->
                    """<html><body><h1>Test</h1><a href="/anime/x/staffel-1">Staffel 1</a></body></html>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val details = AniworldSource().details("https://aniworld.to/anime/x")
        assertEquals("Test", details.title)
        assertEquals("https://aniworld.cc/anime/x", details.url)
        assertEquals("https://aniworld.cc/anime/x/staffel-1", details.seasons.first().url)
    }

    @Test
    fun hdFilmeDomainSwitchKeepsCanonicalLink() = runBlocking {
        Net.transport = { url ->
            when (url) {
                "https://hdfilme.to/filme1/949-heat-stream" -> throw UnknownHostException("down")
                "https://hd-filme.today/filme1/949-heat-stream" ->
                    """<html><body><a href="/filme1/x">HDfilme</a></body></html>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        SourceDomains.doc(SourceId.HD_FILME, "https://hdfilme.to/filme1/949-heat-stream")
        assertEquals("https://hd-filme.today", SourceDomains.base(SourceId.HD_FILME))
        assertEquals(
            "https://hd-filme.today/filme1/949-heat-stream",
            SourceDomains.rewrite(SourceId.HD_FILME, "https://hdfilme.to/filme1/949-heat-stream")
        )
        assertEquals(false, SourceDomains.isSourceUrl(SourceId.HD_FILME, "https://hd-filme.example/filme1/x"))
    }

    @Test
    fun redirectDuringRequestAdoptsNewDomain() = runBlocking {
        Net.followTransport = { url ->
            when (url) {
                "https://filmo.to/popular" ->
                    "https://filmo.cx/popular" to """<html><body><a href="/movies/x">X</a></body></html>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        SourceDomains.doc(SourceId.FILMO, "https://filmo.to/popular")
        assertEquals("https://filmo.cx", SourceDomains.base(SourceId.FILMO))
        assertEquals(
            "https://filmo.cx/movies/x",
            SourceDomains.rewrite(SourceId.FILMO, "https://filmo.to/movies/x")
        )
    }

    @Test
    fun parkedAlternativeDoesNotReplaceDomain() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://serienstream.to/") -> throw UnknownHostException("down")
                url.startsWith("https://serien.domains/") -> throw UnknownHostException("down")
                url.startsWith("https://serienstream.cx/") ->
                    "<html><body>Diese Domain steht zum Verkauf und hat keine Inhalte.</body></html>"
                url.startsWith("https://s.to/") -> "<html><body>Parked domain page without series.</body></html>"
                else -> throw UnknownHostException("down")
            }
        }
        var error: Throwable? = null
        try {
            SerienstreamSource().search("x")
        } catch (t: Throwable) {
            error = t
        }
        assertTrue("original error expected", error is UnknownHostException)
        assertEquals("https://serienstream.to", SourceDomains.base(SourceId.SERIENSTREAM))
    }

    @Test
    fun filmoApiAndRedirectFallBackToAlternative() = runBlocking {
        Net.transport = { url ->
            when (url) {
                "https://filmo.domains/" -> """<script src="/assets/a.js"></script>"""
                "https://filmo.domains/assets/a.js" -> """https://filmo.to https://filmo.cx"""
                "https://filmo.to/n" -> throw UnknownHostException("down")
                "https://filmo.cx/n" -> """{"x":"abc"}"""
                "https://filmo.cx/n/abc" ->
                    """<html><body><a class="open" href="https://byse.example/e/x">Video öffnen</a></body></html>"""
                "https://filmo.cx/n/other" -> throw UnknownHostException("down")
                "https://filmo.to/n/other" -> throw UnknownHostException("down")
                "http://45.10.243.23/n/other" ->
                    """<html><body><a class="open" href="https://byse.example/e/y">Video öffnen</a></body></html>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val json = SourceDomains.postJson(
            SourceId.FILMO,
            "https://filmo.to/n",
            """{"p":"token"}""",
            "https://filmo.to/movies/x",
            "csrf"
        )
        assertEquals("""{"x":"abc"}""", json)
        assertEquals("https://filmo.cx", SourceDomains.base(SourceId.FILMO))
        val followed = SourceDomains.follow(
            SourceId.FILMO,
            "https://filmo.to/n/abc",
            "https://filmo.to/movies/x"
        )
        assertTrue(followed.second.contains("class=\"open\""))
        assertEquals("https://filmo.cx", SourceDomains.base(SourceId.FILMO))
        val fallback = SourceDomains.follow(
            SourceId.FILMO,
            "https://filmo.to/n/other",
            "https://filmo.to/movies/x"
        )
        assertTrue(fallback.second.contains("byse.example/e/y"))
        assertEquals("http://45.10.243.23", SourceDomains.base(SourceId.FILMO))
        assertEquals("http://45.10.243.23/movies/x", SourceDomains.rewrite(SourceId.FILMO, "https://filmo.to/movies/x"))
        assertEquals("http://45.10.243.23", FilmoSource().base)
        assertTrue(SourceDomains.dnsTestHosts().contains("filmo.to"))
    }

    @Test
    fun filmoResolveReloadsTokensAfterDomainSwitch() = runBlocking {
        var pageRequests = 0
        var cxPostCalls = 0
        Net.transport = { url ->
            when (url) {
                "https://filmo.domains/" -> """<script src="/assets/a.js"></script>"""
                "https://filmo.domains/assets/a.js" -> """https://filmo.to https://filmo.cx"""
                "https://filmo.to/" ->
                    """<html><body><a href="/movies/x">Filme</a></body></html>"""
                "https://filmo.cx/" ->
                    """<html><body><a href="/movies/x">Filme</a></body></html>"""
                "https://filmo.to/n" -> throw UnknownHostException("down")
                "https://filmo.cx/n" -> {
                    cxPostCalls++
                    if (cxPostCalls == 1) """{"error":"old token"}""" else """{"x":"abc"}"""
                }
                "https://filmo.cx/movies/x" -> {
                    pageRequests++
                    """<html><head><meta name="csrf-token" content="csrf-new"></head><body>
                       <a href="/movies/x">Filme</a>
                       <div class="provider-row"><span class="provider-row__lang">Deutsch</span>
                       <span data-provider-chip aria-label="Unbekannt" data-p="newtoken"></span>
                       </div></body></html>""".trimIndent()
                }
                "https://filmo.cx/n/abc" ->
                    """<html><body><a class="open" href="https://byse.example/e/x">Video öffnen</a></body></html>"""
                "https://byse.example/e/x" ->
                    """<html><body><script>var file = "https://cdn.example/hls/master.m3u8";</script></body></html>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val old = de.nova.player.core.Hoster("Unbekannt", "Deutsch", "oldtoken|csrf-old")
        val stream = FilmoSource().resolve(old, "https://filmo.to/movies/x")
        assertEquals("https://cdn.example/hls/master.m3u8", stream.url)
        assertEquals("https://filmo.cx", SourceDomains.base(SourceId.FILMO))
        assertEquals(1, pageRequests)
        assertEquals(2, cxPostCalls)
    }

    @Test
    fun fallbackTestsAlternativesInParallelWhenDomainListFails() = runBlocking {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        Net.transport = { _ ->
            active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, active.get()) }
            try {
                delay(500)
                throw UnknownHostException("down")
            } finally {
                active.decrementAndGet()
            }
        }
        val start = System.nanoTime()
        val result = runCatching { AniworldSource().search("dark") }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertTrue("search should fail", result.isFailure)
        assertTrue("alternatives should run together, max $maxActive", maxActive.get() >= 2)
        assertTrue("fallback took ${elapsedMs}ms", elapsedMs < 1500)
        assertEquals("https://aniworld.to", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun domainListScriptsLoadInParallel() = runBlocking {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        Net.transport = { url ->
            when {
                url == "https://aniworld.to/suche?term=dark" ->
                    throw UnknownHostException("down")
                url.startsWith("https://aniworld.domains/assets/") -> {
                    active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, active.get()) }
                    try {
                        delay(500)
                        if (url.endsWith("/c.js")) "https://aniworld.cx" else ""
                    } finally {
                        active.decrementAndGet()
                    }
                }
                url == "https://aniworld.domains/" ->
                    """<script src="/assets/a.js"></script>""" +
                        """<script src="/assets/b.js"></script>""" +
                        """<script src="/assets/c.js"></script>"""
                url == "https://aniworld.cx/suche?term=dark" ->
                    """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                url.startsWith("https://aniworld.") ||
                    url.startsWith("https://anicloud.") ||
                    url.startsWith("http://186.2.175.111/") ->
                    throw UnknownHostException("down")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val start = System.nanoTime()
        val cards = AniworldSource().search("dark")
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertEquals(listOf("https://aniworld.cx/anime/dark"), cards.map { it.url })
        assertTrue("scripts should load together, max $maxActive", maxActive.get() >= 2)
        assertTrue("script loading took ${elapsedMs}ms", elapsedMs < 1200)
        assertEquals("https://aniworld.cx", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun fallbackReturnsQuickWinnerWithoutWaitingForSlowAlternative() = runBlocking {
        Net.transport = { url ->
            when {
                url == "https://aniworld.to/suche?term=dark" ->
                    throw UnknownHostException("down")
                url == "https://aniworld.io/suche?term=dark" ->
                    """<a href="/anime/dark"><img alt="Dark" src="https://x/d.jpg"></a>"""
                url.startsWith("https://aniworld.") ||
                    url.startsWith("https://anicloud.") ||
                    url.startsWith("http://186.2.175.111/") -> {
                    delay(2000)
                    throw UnknownHostException("down")
                }
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val start = System.nanoTime()
        val cards = AniworldSource().search("dark")
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertEquals(listOf("https://aniworld.io/anime/dark"), cards.map { it.url })
        assertTrue("fallback waited ${elapsedMs}ms for dead domains", elapsedMs < 1000)
        assertEquals("https://aniworld.io", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun recoverSkipsAlternativeThatRedirectsToCurrentDomain() = runBlocking {
        Net.transport = { url ->
            if (url.startsWith("https://aniworld.domains/")) {
                throw UnknownHostException("down")
            }
            throw UnknownHostException("down")
        }
        Net.followTransport = { url ->
            when (url) {
                "https://aniworld.cc/" ->
                    "https://aniworld.to/" to validHome("anime")
                "https://aniworld.io/" ->
                    "https://aniworld.io/" to validHome("anime")
                else -> throw UnknownHostException("down")
            }
        }
        assertTrue(SourceDomains.recover(SourceId.ANIWORLD, force = true))
        assertEquals("https://aniworld.io", SourceDomains.base(SourceId.ANIWORLD))
    }

    @Test
    fun filmoHosterFailureDoesNotSwitchDomain() = runBlocking {
        var pageRequests = 0
        Net.transport = { url ->
            when (url) {
                "https://filmo.to/n" -> """{"x":"abc"}"""
                "https://filmo.to/n/abc" ->
                    """<html><body><a class="open" href="https://byse.example/dead">Video öffnen</a></body></html>"""
                "https://byse.example/dead" -> "<html><body>Kein Video vorhanden</body></html>"
                "https://filmo.to/movies/x" -> {
                    pageRequests++
                    """<html><body><a href="/movies/x">Filme</a></body></html>"""
                }
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val old = de.nova.player.core.Hoster("Unbekannt", "Deutsch", "token|csrf")
        val result = runCatching { FilmoSource().resolve(old, "https://filmo.to/movies/x") }
        assertTrue("hoster error expected", result.isFailure)
        assertEquals("https://filmo.to", SourceDomains.base(SourceId.FILMO))
        assertEquals(0, pageRequests)
    }
}
