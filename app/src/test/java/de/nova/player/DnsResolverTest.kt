package de.nova.player

import de.nova.player.core.DnsIssue
import de.nova.player.core.DnsLookup
import de.nova.player.core.DnsProviders
import de.nova.player.core.DnsResolver
import de.nova.player.core.DnsTestResult
import de.nova.player.core.Net
import de.nova.player.core.isPublicAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class DnsResolverTest {

    @Before
    fun setUp() {
        DnsResolver.resetForTests()
        DnsIssue.resetForTests()
    }

    @After
    fun tearDown() {
        DnsResolver.resetForTests()
        DnsIssue.resetForTests()
    }

    private fun v4(last: Byte): InetAddress =
        InetAddress.getByAddress(byteArrayOf(10, 0, 0, last))

    private fun v6(): InetAddress =
        InetAddress.getByAddress(ByteArray(16).also { it[0] = 0x20; it[1] = 0x01 })

    private fun dns(block: (String) -> List<InetAddress>): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = block(hostname)
    }

    @Test
    fun providersUseHttpsAndUnknownFallsBackToSystem() {
        val providers = DnsProviders.all
        assertEquals(DnsProviders.SYSTEM, providers.first().id)
        assertTrue(providers.drop(1).all { it.url?.startsWith("https://") == true })
        assertEquals("cloudflare", DnsProviders.parse("cloudflare"))
        assertEquals(DnsProviders.SYSTEM, DnsProviders.parse("unknown"))
        assertEquals(DnsProviders.SYSTEM, DnsProviders.byId("unknown").id)
        assertFalse(DnsProviders.isValid("http://example.org/dns-query"))
    }

    @Test
    fun chosenResolverIsUsedFirstAndIpv4ComesFirst() {
        var systemCalled = false
        val lookup = DnsLookup(
            selected = dns { listOf(v6(), v4(1)) },
            system = dns {
                systemCalled = true
                emptyList()
            },
            onSelectedFailure = {}
        )
        assertEquals(listOf(v4(1), v6()), lookup.lookup("example.org"))
        assertFalse(systemCalled)
    }

    @Test
    fun failingChosenResolverFallsBackToSystem() {
        var failures = 0
        val expected = listOf(v4(2))
        val lookup = DnsLookup(
            selected = dns { throw UnknownHostException("blocked") },
            system = dns { expected },
            onSelectedFailure = { failures++ }
        )
        assertEquals(expected, lookup.lookup("example.org"))
        assertEquals(1, failures)
    }

    @Test
    fun emptyChosenResolverFallsBackToSystem() {
        var failures = 0
        val expected = listOf(v4(3))
        val lookup = DnsLookup(
            selected = dns { emptyList() },
            system = dns { expected },
            onSelectedFailure = { failures++ }
        )
        assertEquals(expected, lookup.lookup("example.org"))
        assertEquals(0, failures)
    }

    @Test
    fun dnsCheckResultCountsUsableHosts() {
        assertFalse(DnsTestResult(0, 3).allUsable)
        assertFalse(DnsTestResult(2, 3).allUsable)
        assertFalse(DnsTestResult(0, 0).allUsable)
        assertTrue(DnsTestResult(3, 3).allUsable)
    }

    private fun ip(vararg bytes: Int): InetAddress =
        InetAddress.getByAddress(ByteArray(bytes.size) { bytes[it].toByte() })

    @Test
    fun publicAddressCheckRejectsSinkholesAndKeepsRealAddresses() {
        assertFalse(isPublicAddress(ip(0, 0, 0, 0)))
        assertFalse(isPublicAddress(ip(127, 0, 0, 1)))
        assertFalse(isPublicAddress(ip(10, 0, 0, 1)))
        assertFalse(isPublicAddress(ip(172, 16, 0, 1)))
        assertFalse(isPublicAddress(ip(192, 168, 1, 1)))
        assertFalse(isPublicAddress(ip(100, 64, 0, 1)))
        assertFalse(isPublicAddress(ip(169, 254, 1, 1)))
        assertFalse(isPublicAddress(ip(224, 0, 0, 1)))
        assertFalse(isPublicAddress(ip(255, 255, 255, 255)))
        assertFalse(isPublicAddress(ip(0xfc, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(isPublicAddress(ip(0xfe, 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(isPublicAddress(ip(0x20, 0x01, 0x0d, 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertTrue(isPublicAddress(ip(93, 184, 216, 34)))
        assertTrue(isPublicAddress(ip(0x26, 0x06, 0x28, 0x00, 0, 0x22, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
    }

    @Test
    fun dnsTestSkipsPageCheckForSinkholeAddress() = runBlocking {
        DnsResolver.testLookupOverride = { _, _ -> listOf(ip(0, 0, 0, 0)) }
        var checked = false
        val result = DnsResolver.test("system", listOf("a.example", "b.example")) { _, _ ->
            checked = true
            true
        }
        assertEquals(0, result.usable)
        assertFalse(checked)
        assertFalse(result.allUsable)
    }

    @Test
    fun dnsTestCountsOnlyVerifiedHosts() = runBlocking {
        DnsResolver.testLookupOverride = { _, host ->
            if (host == "good.example") listOf(ip(93, 184, 216, 34)) else listOf(ip(93, 184, 216, 35))
        }
        val result = DnsResolver.test("system", listOf("good.example", "fake.example")) { host, _ ->
            host == "good.example"
        }
        assertEquals(1, result.usable)
        assertEquals(2, result.total)
        assertFalse(result.allUsable)
    }

    @Test
    fun streamClientHasNoTotalCallTimeout() {
        assertEquals(0, Net.streamClient.callTimeoutMillis)
    }

    @Test
    fun dnsIssueShowsOnceAndCanShowAgainAfterProviderChange() {
        assertFalse(DnsIssue.visible.value)
        assertTrue(DnsIssue.report())
        assertTrue(DnsIssue.visible.value)
        assertFalse(DnsIssue.report())
        DnsIssue.dismiss()
        assertFalse(DnsIssue.visible.value)
        assertFalse(DnsIssue.report())
        DnsIssue.onProviderChanged()
        assertTrue(DnsIssue.report())
        assertTrue(DnsIssue.visible.value)
    }
}
