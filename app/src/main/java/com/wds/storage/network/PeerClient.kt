package com.wds.storage.network

import com.wds.storage.iroh.IrohNode
import java.net.ConnectException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Gọi tới thiết bị bằng Iroh. [expectedFingerprint] là EndpointId của đối tác (đã biết từ lúc ghép nối
 * hoặc từ QR/NSD); Iroh xác thực đúng khóa đó trong bắt tay nên kẻ giả mạo không vào được.
 */
class PeerClient(private val node: IrohNode) {

    /**
     * [host]/[port]: địa chỉ LAN/USB gợi ý (có thể null). Có gợi ý thì Iroh thử trực tiếp trước,
     * đồng thời vẫn tự tra địa chỉ, đục NAT và dự phòng relay.
     * Mọi lỗi "không tới được" là ConnectException.
     */
    suspend fun connect(
        host: String?,
        port: Int,
        expectedFingerprint: String,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    ): PeerConnection {
        val hint = if (!host.isNullOrBlank() && port in 1..65535) "$host:$port" else null
        val link = node.connect(expectedFingerprint, hint, connectTimeoutMs)
        link.timeoutMs = READ_TIMEOUT_MS
        val direct = hint != null && link.ipPath
        return PeerConnection(link, remote = !direct)
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 15_000
    }
}

/** Các địa chỉ IPv4 của máy này, đưa vào mã QR để máy kia thử đường LAN trước. */
fun localIpv4Addresses(): List<String> = try {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter { !it.isLoopbackAddress }
        .mapNotNull { it.hostAddress }
} catch (e: Exception) {
    emptyList()
}
