package com.wds.storage.location

import com.wds.storage.database.DeviceDao
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.rendezvous.PeerDialer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException

/** Một toạ độ nhận được. Các số âm ở [accuracy]/[speed]/[bearing] nghĩa là máy kia không có giá trị đó. */
data class LocationFix(
    val lat: Double,
    val lon: Double,
    val accuracy: Double,
    val speed: Double,
    val bearing: Double,
    val time: Long,
)

class LocationException(val code: String) : IOException(code)

/** Phía xem: mở phiên tới một thiết bị đã ghép nối (LAN, đục NAT hoặc relay). Chỉ mở khi người dùng vào màn hình vị trí. */
class LocationClient(
    private val dialer: PeerDialer,
    private val deviceDao: DeviceDao,
) {
    suspend fun open(deviceId: String): LocationSession {
        val d = deviceDao.get(deviceId) ?: throw LocationException("unknown_device")
        val conn = dialer.connect(d)
        try {
            val reply = withContext(Dispatchers.IO) {
                conn.send(jsonOf("t" to "loc_open"))
                conn.receive()
            }
            when (reply.optString("t")) {
                "loc_ok" -> Unit
                "loc_denied" -> throw LocationException(reply.optString("reason", "denied"))
                "error" -> throw LocationException(reply.optString("reason", "error"))
                else -> throw LocationException("protocol")
            }
            conn.setTimeout(CLIENT_READ_TIMEOUT_MS)
            return LocationSession(conn)
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }

    private companion object {
        const val CLIENT_READ_TIMEOUT_MS = 12_000
    }
}

class LocationSession internal constructor(private val conn: PeerConnection) : Closeable {
    /**
     * Chạy tới khi phiên kết thúc rồi trả mã lý do: `stopped` (máy kia tắt chia sẻ), `closed` (mình đóng),
     * `disconnected` (rớt kết nối/quá hạn). [onWait] gọi khi máy kia còn sống nhưng chưa có toạ độ mới.
     */
    suspend fun run(onFix: (LocationFix) -> Unit, onWait: () -> Unit): String = withContext(Dispatchers.IO) {
        try {
            coroutineScope {
                val pinger = launch {
                    while (isActive) {
                        delay(PING_MS)
                        conn.send(jsonOf("t" to "ping"))
                    }
                }
                try {
                    var reason = "stopped"
                    loop@ while (true) {
                        val m = conn.receive()
                        when (m.optString("t")) {
                            "loc" -> onFix(
                                LocationFix(
                                    m.getDouble("lat"), m.getDouble("lon"), m.optDouble("acc", -1.0),
                                    m.optDouble("spd", -1.0), m.optDouble("brg", -1.0), m.optLong("ts"),
                                )
                            )
                            "loc_wait" -> onWait()
                            "loc_end" -> {
                                reason = m.optString("reason", "stopped")
                                break@loop
                            }
                        }
                    }
                    reason
                } finally {
                    pinger.cancel()
                }
            }
        } catch (e: IOException) {
            "disconnected"
        }
    }

    override fun close() = conn.close()

    private companion object {
        const val PING_MS = 4_000L
    }
}
