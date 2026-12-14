package com.wds.storage.rendezvous

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.database.DeviceEntity
import com.wds.storage.network.PeerClient
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.UsbLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress

enum class Route { LAN, USB, DIRECT, RELAY }

/**
 * Cách duy nhất để app mở kết nối tới một thiết bị đã ghép nối. Một lần gọi Iroh gom mọi đường:
 * địa chỉ LAN/USB đã biết (nếu có), tra địa chỉ theo EndpointId, đục NAT, rồi relay dự phòng.
 * Mọi lỗi "không tới được" là ConnectException để hàng đợi truyền hiểu là đáng chờ.
 */
class PeerDialer(
    private val client: PeerClient,
) {
    private val _routes = MutableStateFlow<Map<String, Route>>(emptyMap())
    val routes: StateFlow<Map<String, Route>> = _routes

    /** Iroh luôn có thể thử đường từ xa theo EndpointId. */
    val remoteEnabled: Boolean get() = true

    fun routeOf(id: String): Route? = _routes.value[id]

    private fun setRoute(id: String, r: Route) = _routes.update { it + (id to r) }

    suspend fun connect(d: DeviceEntity): PeerConnection {
        val fp = d.fingerprint ?: throw ConnectException(Loc.t(R.string.the_device_isn_t_paired))
        val host = d.host?.takeIf { it.isNotBlank() && d.port in 1..65535 }
        val c = client.connect(host, d.port, fp)
        setRoute(d.id, classify(host, c))
        return c
    }

    /** Ghép nối bằng QR từ xa: chỉ có EndpointId, không có địa chỉ gợi ý. */
    suspend fun connectRemote(id: String, fp: String): PeerConnection {
        val c = client.connect(null, 0, fp)
        setRoute(id, if (c.hasIpPath) Route.DIRECT else Route.RELAY)
        return c
    }

    private fun classify(host: String?, c: PeerConnection): Route {
        if (!c.hasIpPath) return Route.RELAY
        if (host == null) return Route.DIRECT
        if (UsbLink.isUsbAddress(host)) return Route.USB
        val a = runCatching { InetAddress.getByName(host) }.getOrNull() as? Inet4Address
        return if (a != null && (a.isSiteLocalAddress || a.isLinkLocalAddress)) Route.LAN else Route.DIRECT
    }
}
