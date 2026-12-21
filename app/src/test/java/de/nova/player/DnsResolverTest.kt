package de.nova.player

import de.nova.player.core.DnsIssue
import de.nova.player.core.DnsLookup
import de.nova.player.core.DnsProviders
import de.nova.player.core.DnsResolver
import de.nova.player.core.DnsTestResult
import de.nova.player.core.Net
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
    fun dnsCheckResultCountsAnsweredHosts() {
        assertFalse(DnsTestResult(0, 3).allAnswered)
        assertFalse(DnsTestResult(2, 3).allAnswered)
        assertFalse(DnsTestResult(0, 0).allAnswered)
        assertTrue(DnsTestResult(3, 3).allAnswered)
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
