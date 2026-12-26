package com.wds.storage.network

import com.wds.storage.R
import com.wds.storage.Loc
import android.util.Log
import com.wds.storage.database.DeviceDao
import com.wds.storage.device.DeviceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * Liên kết IP qua cáp USB: USB tethering (rndis/ncm) hoặc bộ chuyển USB-Ethernet. Tầng TLS và giao thức
 * truyền giữ nguyên; chỉ khác là hai máy nằm chung một mạng riêng qua dây nên nhanh và ổn định hơn Wi-Fi.
 */
object UsbLink {
    data class Iface(val name: String, val address: String, val prefix: Int, val broadcast: String)

    /** Địa chỉ của máy kia khi nối thẳng qua cáp (xem CableRelay). */
    const val CABLE_HOST = "127.0.0.1"

    private val USB_NAME = Regex("^(rndis|usb|ncm|eth|enx)\\d*.*")

    fun interfaces(): List<Iface> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && USB_NAME.matches(it.name) }
            .flatMap { ni ->
                ni.interfaceAddresses.filter { it.address is Inet4Address }.map { ia ->
                    val a = ia.address as Inet4Address
                    val bc = ia.broadcast ?: broadcastOf(a, ia.networkPrefixLength.toInt())
                    Iface(ni.name, a.hostAddress ?: "", ia.networkPrefixLength.toInt(), bc.hostAddress ?: "")
                }
            }
            .filter { it.address.isNotEmpty() && it.broadcast.isNotEmpty() && !it.address.startsWith("169.254.") }
    } catch (e: Exception) {
        emptyList()
    }

    /** host có nằm trong mạng con của một giao diện USB đang hoạt động không. */
    fun isUsbAddress(host: String): Boolean {
        if (host == CABLE_HOST) return com.wds.storage.usb.UsbFile.relay != null
        val h = runCatching { InetAddress.getByName(host) }.getOrNull() as? Inet4Address ?: return false
        val ip = toInt(h.address)
        return interfaces().any { f ->
            val mask = if (f.prefix <= 0) 0 else -1 shl (32 - f.prefix)
            val own = toInt(InetAddress.getByName(f.address).address)
            (ip and mask) == (own and mask)
        }
    }

    private fun toInt(a: ByteArray): Int =
        ((a[0].toInt() and 255) shl 24) or ((a[1].toInt() and 255) shl 16) or
            ((a[2].toInt() and 255) shl 8) or (a[3].toInt() and 255)

    private fun broadcastOf(a: Inet4Address, prefix: Int): InetAddress {
        val mask = if (prefix <= 0) 0 else -1 shl (32 - prefix)
        val b = toInt(a.address) or mask.inv()
        return InetAddress.getByAddress(
            byteArrayOf((b ushr 24).toByte(), (b ushr 16).toByte(), (b ushr 8).toByte(), b.toByte())
        )
    }
}

/**
 * Khi có liên kết USB: mỗi 2 giây phát một gói UDP "WDS1;<id>;<cổng>" vào địa chỉ broadcast của giao diện USB
 * và lắng nghe gói của máy kia. Chỉ chấp nhận từ thiết bị ĐÃ ghép nối và từ địa chỉ trong mạng USB. Gói này chỉ
 * là gợi ý địa chỉ; kết nối thật vẫn là TLS hai chiều ghim chứng chỉ nên giả mạo gói chỉ gây lỗi kết nối.
 */
class UsbDiscovery(
    private val scope: CoroutineScope,
    private val selfId: String,
    private val deviceDao: DeviceDao,
    private val repo: DeviceRepository,
    private val serverPort: () -> Int,
) {
    private val seen = ConcurrentHashMap<String, Long>()
    private val lastProbe = ConcurrentHashMap<String, Long>()

    /** Máy này vừa nhận beacon từ thiết bị đó qua USB (trong vài giây qua). */
    fun hasLink(id: String): Boolean = System.currentTimeMillis() - (seen[id] ?: 0L) < FRESH_MS

    /** Lần cuối nghe được máy kia qua cáp (kể cả máy chưa ghép nối), dùng cho trang kiểm tra. */
    @Volatile var lastHeard = 0L
        private set
    @Volatile var lastHeardPaired = false
        private set

    /** Máy kia chào qua cáp: trỏ địa chỉ của nó vào cổng chuyển tiếp cục bộ. */
    fun onCable(id: String, proxyPort: Int) {
        scope.launch(Dispatchers.IO) { handle("WDS1;$id;$proxyPort", UsbLink.CABLE_HOST) }
    }

    fun start() {
        scope.launch(Dispatchers.IO) { listen() }
        scope.launch(Dispatchers.IO) { announce() }
    }

    private suspend fun announce() {
        while (true) {
            val links = UsbLink.interfaces()
            val port = serverPort()
            if (links.isNotEmpty() && port != 0) {
                val data = "WDS1;$selfId;$port".toByteArray(Charsets.UTF_8)
                for (l in links) {
                    runCatching {
                        DatagramSocket(InetSocketAddress(InetAddress.getByName(l.address), 0)).use { s ->
                            s.broadcast = true
                            s.send(DatagramPacket(data, data.size, InetAddress.getByName(l.broadcast), PORT))
                        }
                    }
                }
            }
            delay(if (links.isEmpty()) IDLE_MS else BEACON_MS)
        }
    }

    private suspend fun listen() {
        while (true) {
            try {
                DatagramSocket(null as java.net.SocketAddress?).use { s ->
                    s.reuseAddress = true
                    s.bind(InetSocketAddress(PORT))
                    s.broadcast = true
                    s.soTimeout = 3_000
                    val buf = ByteArray(256)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val p = DatagramPacket(buf, buf.size)
                        try {
                            s.receive(p)
                        } catch (e: SocketTimeoutException) {
                            continue
                        }
                        val host = p.address?.hostAddress ?: continue
                        val text = String(p.data, 0, p.length, Charsets.UTF_8)
                        // Trả lời thẳng (unicast): nhiều máy chỉ phát broadcast được một chiều qua cáp.
                        // Gói trả lời dùng nhãn WDS1R để không ai trả lời lại lần nữa.
                        val port = serverPort()
                        if (text.startsWith("WDS1;") && !text.startsWith("WDS1;$selfId;") && port != 0 && UsbLink.isUsbAddress(host)) {
                            val r = "WDS1R;$selfId;$port".toByteArray(Charsets.UTF_8)
                            runCatching { s.send(DatagramPacket(r, r.size, p.address, PORT)) }
                        }
                        handle(text, host)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.usb_beacon_listener_error, e.javaClass.simpleName, e.message))
                delay(5_000)
            }
        }
    }

    private suspend fun handle(msg: String, host: String) {
        val parts = msg.split(';')
        if (parts.size != 3 || (parts[0] != "WDS1" && parts[0] != "WDS1R")) return
        val id = parts[1]
        val port = parts[2].toIntOrNull() ?: return
        if (id == selfId || port !in 1..65535) return
        if (!UsbLink.isUsbAddress(host)) return
        val d = deviceDao.get(id)
        lastHeard = System.currentTimeMillis()
        lastHeardPaired = d != null && !d.isLocal && d.fingerprint != null
        if (d == null || d.isLocal || d.fingerprint == null) return
        val now = System.currentTimeMillis()
        seen[id] = now
        val changed = d.host != host || d.port != port
        if (changed) deviceDao.updateEndpoint(id, host, port)
        if ((changed || !d.isOnline) && now - (lastProbe[id] ?: 0L) > PROBE_GAP_MS) {
            lastProbe[id] = now
            repo.refreshStatus(id)
        }
    }

    private companion object {
        const val TAG = "UsbDiscovery"
        const val PORT = 47831
        const val BEACON_MS = 2_000L
        const val IDLE_MS = 3_000L
        const val FRESH_MS = 10_000L
        const val PROBE_GAP_MS = 5_000L
    }
}
