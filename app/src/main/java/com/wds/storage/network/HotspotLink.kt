package com.wds.storage.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow

/** Hotspot nội bộ: sống theo tiến trình app, không tắt khi rời màn hình. */
object HotspotLink {
    data class Ap(val ssid: String, val pass: String)

    val ap = MutableStateFlow<Ap?>(null)
    val joined = MutableStateFlow(false)
    val failed = MutableStateFlow(false)
    val active: Boolean get() = ap.value != null || joined.value

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var starting = false
    private const val PREFIX = "WDSH1:"

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun start(ctx: Context) {
        if (starting || reservation != null) return
        starting = true
        failed.value = false
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        runCatching {
            wifi.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                        starting = false
                        reservation = r
                        ap.value = if (Build.VERSION.SDK_INT >= 30) {
                            val c = r.softApConfiguration
                            Ap(c.ssid.orEmpty(), c.passphrase.orEmpty())
                        } else {
                            val c = r.wifiConfiguration
                            Ap(c?.SSID.orEmpty(), c?.preSharedKey.orEmpty())
                        }
                    }

                    override fun onStopped() = stop()

                    override fun onFailed(reason: Int) {
                        starting = false
                        failed.value = true
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        }.onFailure {
            starting = false
            failed.value = true
        }
    }

    fun stop() {
        runCatching { reservation?.close() }
        reservation = null
        starting = false
        ap.value = null
    }

    /** open = mã Wi-Fi chuẩn (camera nào cũng quét được); ngược lại mã riêng của app (chỉ che, không phải mã hoá). */
    fun code(a: Ap, open: Boolean): String {
        fun esc(s: String) = s.replace(Regex("""([\\;,:"])"""), """\\$1""")
        return if (open) "WIFI:T:WPA;S:${esc(a.ssid)};P:${esc(a.pass)};;"
        else PREFIX + Base64.encodeToString("${a.ssid}\n${a.pass}".toByteArray(), Base64.NO_WRAP)
    }

    fun parse(text: String): Ap? = runCatching {
        require(text.startsWith(PREFIX))
        val (s, p) = String(Base64.decode(text.removePrefix(PREFIX), Base64.NO_WRAP)).split('\n', limit = 2)
        Ap(s, p)
    }.getOrNull()

    @RequiresApi(29)
    fun join(ctx: Context, a: Ap) {
        leave(ctx)
        failed.value = false
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(WifiNetworkSpecifier.Builder().setSsid(a.ssid).setWpa2Passphrase(a.pass).build())
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                cm.bindProcessToNetwork(network) // mọi kết nối của app đi qua hotspot
                joined.value = true
            }

            override fun onLost(network: Network) = leave(ctx)

            override fun onUnavailable() {
                failed.value = true
                leave(ctx)
            }
        }
        callback = cb
        runCatching { cm.requestNetwork(request, cb) }.onFailure { failed.value = true }
    }

    fun leave(ctx: Context) {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        cm.bindProcessToNetwork(null)
        joined.value = false
    }
}
