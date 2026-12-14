package com.wds.storage.discovery

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

data class DiscoveredDevice(val id: String, val name: String, val host: String, val port: Int, val endpointId: String = "")

/** Một yêu cầu resolve đang chờ; attempt đếm số lần đã thử để dừng sau vài lần. */
private class PendingResolve(val info: NsdServiceInfo, val attempt: Int = 0)

/**
 * Quảng bá và tìm thiết bị cùng LAN bằng NSD (mDNS/DNS-SD), loại dịch vụ _wdstorage._tcp.
 * NsdManager chỉ cho phép một resolve tại một thời điểm nên các yêu cầu được xếp hàng.
 */
class NsdDiscovery(
    context: Context,
    private val selfId: String,
    private val scope: CoroutineScope,
    /** EndpointId Iroh của máy này, quảng bá để máy kia gọi được khi ghép nối bằng PIN. */
    private val endpointId: () -> String,
) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val found = MutableStateFlow<Map<String, DiscoveredDevice>>(emptyMap())
    private val queue = Channel<PendingResolve>(Channel.UNLIMITED)

    val devices: Flow<List<DiscoveredDevice>> =
        found.map { m -> m.values.sortedBy { it.name.lowercase() } }

    private var regListener: NsdManager.RegistrationListener? = null
    private var discListener: NsdManager.DiscoveryListener? = null
    private var worker: Job? = null

    @Synchronized
    fun register(port: Int, name: String, attempt: Int = 0) {
        regListener?.let { runCatching { nsd.unregisterService(it) } }
        val info = NsdServiceInfo()
        info.serviceName = "wds-" + selfId.take(8)
        info.serviceType = TYPE
        info.setPort(port)
        info.setAttribute("id", selfId)
        info.setAttribute("name", name.take(40))
        runCatching { info.setAttribute("eid", endpointId()) }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) { Log.i(TAG, Loc.t(R.string.registered, i.serviceName)) }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {
                val self = this
                Log.w(TAG, Loc.t(R.string.registration_error_attempt, code, attempt + 1))
                // Một số máy (Samsung...) hay trả lỗi thoáng qua: không đăng ký được thì các máy khác không thấy ta.
                if (attempt < REGISTER_RETRIES) {
                    scope.launch {
                        delay(REGISTER_RETRY_DELAY_MS * (attempt + 1))
                        synchronized(this@NsdDiscovery) {
                            if (regListener === self) register(port, name, attempt + 1)
                        }
                    }
                }
            }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        regListener = l
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
    }

    @Synchronized
    fun startDiscovery() {
        if (discListener != null) return
        worker = scope.launch {
            for (p in queue) {
                val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { resolve(p.info) }
                if (resolved != null) {
                    handleResolved(resolved)
                } else if (p.attempt < RESOLVE_RETRIES) {
                    // Resolve hay lỗi (đang bận, mạng chập chờn). NSD chỉ báo "found" một lần nên không thử lại
                    // thì máy đó sẽ không bao giờ được thấy. Xếp lại hàng sau một lúc, không chặn các máy khác.
                    scope.launch {
                        delay(RESOLVE_RETRY_DELAY_MS * (p.attempt + 1))
                        queue.trySend(PendingResolve(p.info, p.attempt + 1))
                    }
                }
            }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceType.contains("_wdstorage._tcp")) queue.trySend(PendingResolve(info))
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                found.update { it - info.serviceName }
            }
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w(TAG, Loc.t(R.string.discovery_error, code)) }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        discListener = l
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, l)
    }

    /** Đăng ký và quét lại từ đầu, dùng khi đổi mạng (địa chỉ IP đổi, bản ghi mDNS cũ không còn đúng). */
    @Synchronized
    fun restart(port: Int, name: String) {
        stop()
        register(port, name)
        startDiscovery()
    }

    @Synchronized
    fun stop() {
        discListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        regListener?.let { runCatching { nsd.unregisterService(it) } }
        discListener = null
        regListener = null
        worker?.cancel()
        found.value = emptyMap()
    }

    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? =
        suspendCancellableCoroutine { cont ->
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) {
                    if (cont.isActive) cont.resume(null)
                }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(i)
                }
            })
        }

    private fun handleResolved(r: NsdServiceInfo) {
        val id = r.attributes["id"]?.decodeToString() ?: return
        if (id == selfId) return
        val name = r.attributes["name"]?.decodeToString() ?: r.serviceName
        val eid = r.attributes["eid"]?.decodeToString()?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } } ?: ""
        // Chỉ dùng IPv4: địa chỉ IPv6 link-local cần scope id nên không kết nối ổn định.
        val host = (r.host as? Inet4Address)?.hostAddress ?: return
        found.update { it + (r.serviceName to DiscoveredDevice(id, name, host, r.port, eid)) }
    }

    private companion object {
        const val TAG = "NsdDiscovery"
        const val TYPE = "_wdstorage._tcp."
        const val RESOLVE_TIMEOUT_MS = 5_000L
        const val RESOLVE_RETRIES = 4
        const val RESOLVE_RETRY_DELAY_MS = 2_000L
        const val REGISTER_RETRIES = 4
        const val REGISTER_RETRY_DELAY_MS = 3_000L
    }
}
