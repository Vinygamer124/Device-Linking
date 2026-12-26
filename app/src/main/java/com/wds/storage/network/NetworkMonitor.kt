package com.wds.storage.network

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

data class NetworkState(val connected: Boolean, val transport: String, val cellular: Boolean = false)

class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Đang chỉ có dữ liệu di động (không Wi-Fi/Ethernet). Mạng USB không tính là di động. */
    fun isCellularNow(): Boolean {
        if (HotspotLink.active) return false
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    val state: Flow<NetworkState> = callbackFlow {
        fun current(): NetworkState {
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            return when {
                HotspotLink.active -> NetworkState(true, "Hotspot")
                // Chỉ có liên kết USB (không Wi-Fi/di động) vẫn tính là có mạng để truyền tệp.
                caps == null && UsbLink.interfaces().isNotEmpty() -> NetworkState(true, "USB")
                caps == null -> NetworkState(false, Loc.t(R.string.no_network))
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkState(true, "Wi-Fi")
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkState(true, "Ethernet")
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkState(true, Loc.t(R.string.mobile_data), cellular = true)
                else -> NetworkState(true, Loc.t(R.string.other))
            }
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(current()) }
            override fun onLost(network: Network) { trySend(current()) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(current()) }
        }
        cm.registerDefaultNetworkCallback(callback)
        trySend(current())
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
