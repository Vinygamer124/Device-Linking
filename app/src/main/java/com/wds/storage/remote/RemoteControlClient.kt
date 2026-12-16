package com.wds.storage.remote

import com.wds.storage.database.DeviceDao
import com.wds.storage.network.Frames
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.rendezvous.PeerDialer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.json.JSONObject
import android.os.Process
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException

/** Máy kia từ chối hoặc không đáp ứng được; [code] là `reason` trong `rc_denied` hoặc mã nội bộ. */
class RcException(val code: String) : IOException(code)

/** Phía điều khiển: mở phiên tới một thiết bị đã ghép nối (LAN, đục NAT hoặc relay qua [PeerDialer]). */
class RemoteControlClient(
    private val dialer: PeerDialer,
    private val deviceDao: DeviceDao,
) {
    suspend fun open(deviceId: String, mode: String = "video"): RcSession {
        val d = deviceDao.get(deviceId) ?: throw RcException("unknown_device")
        val conn = dialer.connect(d)
        try {
            val reply = withContext(Dispatchers.IO) {
                conn.send(jsonOf("t" to "rc_open", "mode" to mode))
                conn.receive()
            }
            when (reply.optString("t")) {
                "rc_ok" -> Unit
                "rc_denied" -> throw RcException(reply.optString("reason", "denied"))
                "error" -> throw RcException(reply.optString("reason", "error"))
                else -> throw RcException("protocol")
            }
            conn.setTimeout(Rc.CLIENT_READ_TIMEOUT_MS)
            return RcSession(conn, reply.optInt("w"), reply.optInt("h"), reply.optString("mode", "video"))
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }
}

/**
 * Một phiên điều khiển đang mở. Mỗi chiều chỉ có đúng một bên ghi: [pump] ghi JSON (lấy từ hàng đợi [send]) và đọc khung.
 */
class RcSession internal constructor(
    private val conn: PeerConnection,
    val width: Int,
    val height: Int,
    /** "video" (ghi màn hình) hoặc "tree" (khung dây) — theo `rc_ok` của máy kia. */
    val mode: String = "video",
) : Closeable {
    private val outgoing = Channel<JSONObject>(Channel.UNLIMITED)

    /** Nhận mỗi ảnh chụp cây giao diện ở chế độ khung dây; gọi từ luồng đọc mạng. */
    @Volatile var onTree: ((RcTree) -> Unit)? = null

    /** Thông báo trạng thái từ máy kia ([Rc.PKT_NOTE], vd `screen:off`); gọi từ luồng đọc mạng. */
    @Volatile var onNote: ((String) -> Unit)? = null

    /** Không chặn; có thể gọi từ luồng giao diện. */
    fun send(msg: JSONObject) {
        outgoing.trySend(msg)
    }

    /**
     * Chạy tới khi phiên kết thúc rồi trả mã lý do: `capture_stopped` (máy kia tắt chia sẻ), `closed` (mình đóng),
     * `disconnected` (rớt kết nối/quá hạn), `ended`. Hình và tiếng được đẩy thẳng vào [player]
     * (giải mã phần cứng chạy ở luồng riêng của nó nên luồng đọc mạng không bao giờ bị chặn bởi giải mã).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun pump(player: RcPlayer): String = withContext(Dispatchers.IO) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        coroutineScope {
            val writer = launch {
                try {
                    var acked = -1L
                    var lastAckAt = 0L
                    var lastSentAt = SystemClock.uptimeMillis()
                    while (true) {
                        val r = select<ChannelResult<JSONObject>?> {
                            outgoing.onReceiveCatching { it }
                            onTimeout(ACK_MS) { null }
                        }
                        if (r != null) {
                            if (r.isClosed) break
                            r.getOrNull()?.let { conn.send(it); lastSentAt = SystemClock.uptimeMillis() }
                        }
                        val now = SystemClock.uptimeMillis()
                        val rx = received
                        if (rx != acked && now - lastAckAt >= ACK_MS / 2) {
                            // Báo máy kia đã nhận tới đâu: nó dựa vào đây để biết mạng có đang dồn trễ không.
                            conn.send(jsonOf("t" to "ack", "b" to rx))
                            acked = rx
                            lastAckAt = now
                            lastSentAt = now
                        } else if (now - lastSentAt >= Rc.CLIENT_PING_MS) {
                            conn.send(jsonOf("t" to "ping"))
                            lastSentAt = now
                        }
                    }
                } catch (e: IOException) {
                    // Socket đã đóng; luồng đọc sẽ báo.
                } finally {
                    conn.close()
                }
            }
            try {
                readFrames(player)
            } finally {
                writer.cancel()
                close()
            }
        }
    }

    private fun readFrames(player: RcPlayer): String {
        val buf = ByteArray(Frames.SIZE)
        val asm = ByteArrayOutputStream(128 * 1024)
        var asmKey = false
        var asmOk = false
        try {
            while (true) {
                val n = conn.receiveFrame(buf)
                if (n == 0) return "ended"
                if (buf[0].toInt() != Rc.PKT_PING && buf[0].toInt() != Rc.PKT_END) received += n
                when (buf[0].toInt()) {
                    Rc.PKT_VCONFIG -> if (n > 9) {
                        val w = readInt(buf, 1)
                        val h = readInt(buf, 5)
                        player.onVideoConfig(w, h, buf.copyOfRange(9, n))
                    }
                    Rc.PKT_VIDEO -> if (n > 2) {
                        val flags = buf[1].toInt()
                        if (flags and Rc.VF_FIRST != 0) {
                            asm.reset()
                            asmKey = flags and Rc.VF_KEY != 0
                            asmOk = true
                        }
                        if (asmOk) {
                            asm.write(buf, 2, n - 2)
                            if (flags and Rc.VF_LAST != 0) {
                                player.onVideoUnit(asmKey, asm.toByteArray())
                                asm.reset()
                                asmOk = false
                            }
                        }
                    }
                    Rc.PKT_ACONFIG -> if (n > 6) {
                        player.onAudioConfig(readInt(buf, 1), buf[5].toInt(), buf.copyOfRange(6, n))
                    }
                    Rc.PKT_AUDIO -> if (n > 1) player.onAudio(buf.copyOfRange(1, n))
                    Rc.PKT_TREE -> if (n > 1) RcTree.parse(String(buf, 1, n - 1, Charsets.UTF_8))?.let { onTree?.invoke(it) }
                    Rc.PKT_NOTE -> if (n > 1) onNote?.invoke(String(buf, 1, n - 1, Charsets.UTF_8))
                    Rc.PKT_END -> return String(buf, 1, n - 1, Charsets.UTF_8).ifEmpty { "ended" }
                    else -> Unit // PKT_PING và gói lạ
                }
            }
        } catch (e: IOException) {
            return if (closed) "closed" else "disconnected"
        }
    }

    private fun readInt(a: ByteArray, off: Int): Int =
        ((a[off].toInt() and 0xFF) shl 24) or ((a[off + 1].toInt() and 0xFF) shl 16) or
            ((a[off + 2].toInt() and 0xFF) shl 8) or (a[off + 3].toInt() and 0xFF)

    @Volatile private var closed = false

    /** Tổng byte khung dữ liệu đã nhận (trừ ping/kết thúc); gửi lại máy kia trong tin ack. */
    @Volatile private var received = 0L

    private companion object {
        const val ACK_MS = 100L
    }

    /** Đóng phiên (gọi từ luồng bất kỳ). */
    override fun close() {
        closed = true
        runCatching { outgoing.trySend(jsonOf("t" to "bye")) }
        outgoing.close()
        conn.close()
    }
}
