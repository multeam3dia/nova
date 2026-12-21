package de.nova.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** One DNS choice for the app. A null URL means the system DNS. */
data class DnsProvider(
    val id: String,
    val label: String,
    val url: String?
)

object DnsProviders {
    const val SYSTEM = "system"

    val all: List<DnsProvider> = listOf(
        DnsProvider(SYSTEM, "System", null),
        DnsProvider("cloudflare", "Cloudflare", "https://cloudflare-dns.com/dns-query"),
        DnsProvider("google", "Google", "https://dns.google/dns-query"),
        DnsProvider("quad9", "Quad9", "https://dns.quad9.net/dns-query"),
        DnsProvider("adguard", "AdGuard", "https://dns.adguard-dns.com/dns-query"),
        DnsProvider("dns4eu", "DNS4EU", "https://unfiltered.joindns4.eu/dns-query"),
        DnsProvider("opendns", "OpenDNS", "https://doh.opendns.com/dns-query")
    )

    private val ids = all.map { it.id }.toSet()

    fun isValid(id: String?): Boolean = id != null && id in ids

    fun parse(raw: String?): String = if (isValid(raw)) raw!! else SYSTEM

    fun byId(id: String?): DnsProvider =
        all.firstOrNull { it.id == parse(id) } ?: all.first()
}

data class DnsTestResult(val answered: Int, val total: Int) {
    val allAnswered: Boolean get() = total > 0 && answered == total
}

/**
 * Uses the chosen DNS resolver first and falls back to the system resolver
 * when it fails or gives no address. Addresses stay IPv4 first, like before.
 */
internal class DnsLookup(
    private val selected: Dns?,
    private val system: Dns,
    private val onSelectedFailure: () -> Unit
) : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        if (selected != null) {
            try {
                val addresses = selected.lookup(hostname)
                if (addresses.isNotEmpty()) return Net.ipv4First(addresses)
            } catch (e: Exception) {
                onSelectedFailure()
            }
        }
        return Net.ipv4First(system.lookup(hostname))
    }
}

/**
 * App-wide DNS resolver. The active provider can change at runtime and is
 * used by OkHttp clients, the player and cover loading.
 */
object DnsResolver : Dns {

    @Volatile
    private var providerId = DnsProviders.SYSTEM

    @Volatile
    private var current: Dns = DnsLookup(null, Dns.SYSTEM) {}

    @Volatile
    var onTrace: ((String) -> Unit)? = null

    override fun lookup(hostname: String): List<InetAddress> = current.lookup(hostname)

    @Synchronized
    fun setProvider(id: String) {
        val clean = DnsProviders.parse(id)
        if (clean == providerId) return
        val provider = DnsProviders.byId(clean)
        val doh = provider.url?.let { buildDoh(it) }
        providerId = clean
        current = DnsLookup(doh, Dns.SYSTEM) {
            onTrace?.invoke("${provider.label}: DNS über HTTPS fehlgeschlagen, System wird versucht")
        }
    }

    /**
     * Tests the chosen provider itself, without the system fallback, for the
     * given hostnames. All lookups run at the same time.
     */
    suspend fun test(id: String, hostnames: List<String>): DnsTestResult =
        withContext(Dispatchers.IO) {
            val provider = DnsProviders.byId(id)
            val resolver = if (provider.url == null) {
                Dns.SYSTEM
            } else {
                buildDoh(provider.url)
            } ?: return@withContext DnsTestResult(0, hostnames.size)
            val results = coroutineScope {
                hostnames.map { hostname ->
                    async {
                        try {
                            resolver.lookup(hostname).isNotEmpty()
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            false
                        }
                    }
                }.awaitAll()
            }
            DnsTestResult(results.count { it }, hostnames.size)
        }

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Net.ipv4First(Dns.SYSTEM.lookup(hostname))
            })
            .build()
    }

    private fun buildDoh(url: String): Dns? = try {
        val parsed = url.toHttpUrlOrNull()
        if (parsed == null || !parsed.isHttps) {
            null
        } else {
            DnsOverHttps.Builder()
                .client(dohClient)
                .url(parsed)
                .build()
        }
    } catch (e: Exception) {
        onTrace?.invoke("DNS über HTTPS konnte nicht eingerichtet werden")
        null
    }

    internal fun resetForTests() {
        providerId = DnsProviders.SYSTEM
        current = DnsLookup(null, Dns.SYSTEM) {}
        onTrace = null
    }
}

/**
 * Shows the DNS help dialog once per app run (or until the provider changes)
 * after the source requests fail only because the name cannot be resolved.
 */
object DnsIssue {
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    private var shown = false

    @Synchronized
    fun report(): Boolean {
        if (shown) return false
        shown = true
        _visible.value = true
        return true
    }

    @Synchronized
    fun dismiss() {
        _visible.value = false
    }

    /** A new DNS choice may fail too, so the dialog can show again then. */
    @Synchronized
    fun onProviderChanged() {
        shown = false
    }

    @Synchronized
    internal fun resetForTests() {
        shown = false
        _visible.value = false
    }
}
