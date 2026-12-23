package de.nova.player.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

/** Checks whether a silent update download may use the current connection. */
object UpdateNetwork {

    /** True when the device has a connection that is not metered (usually WLAN). */
    fun isUnmetered(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = manager.activeNetwork
                val caps = network?.let { manager.getNetworkCapabilities(it) }
                caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            } else {
                @Suppress("DEPRECATION")
                val info = manager.activeNetworkInfo
                @Suppress("DEPRECATION")
                info != null && info.isConnected &&
                    info.type == ConnectivityManager.TYPE_WIFI
            }
        }.getOrDefault(false)
    }
}
