package de.nova.player.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Counts the moments when the network comes back after being gone. The count
 * starts at the state when the watcher starts, so a late collector still sees
 * a reconnect that happened before it started.
 */
class NetworkTransition(initialOnline: Boolean) {
    private var online = initialOnline
    private var count = 0L

    @Synchronized
    fun update(onlineNow: Boolean): Long {
        if (onlineNow && !online) count++
        online = onlineNow
        return count
    }
}

/**
 * Watches whether the device has a network connection. The offline start uses
 * this to offer the offline mode and to refresh the start page on return.
 */
class NetworkAvailability(context: Context) {
    private val manager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val _online = MutableStateFlow(isOnline())
    val online: StateFlow<Boolean> = _online.asStateFlow()
    private val transition = NetworkTransition(_online.value)
    private val _reconnects = MutableStateFlow(0L)
    /** Number of offline-to-online changes since the watcher started. */
    val reconnects: StateFlow<Long> = _reconnects.asStateFlow()
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refresh()
        }

        override fun onLost(network: Network) {
            refresh()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            refresh()
        }

        override fun onUnavailable() {
            refresh()
        }
    }

    fun start() {
        val cm = manager ?: return
        if (registered) return
        registered = true
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
            }
        }.onFailure { registered = false }
        refresh()
    }

    @Synchronized
    fun refresh() {
        val onlineNow = isOnline()
        _online.value = onlineNow
        val count = transition.update(onlineNow)
        if (_reconnects.value != count) _reconnects.value = count
    }

    private fun isOnline(): Boolean {
        val cm = manager ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                @Suppress("DEPRECATION")
                info != null && info.isConnected
            }
        }.getOrDefault(false)
    }
}
