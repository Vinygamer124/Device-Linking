package com.wds.storage.remote

import android.os.Process
import android.os.SystemClock
import com.wds.storage.bt.BtAssist
import com.wds.storage.bt.BtChannel
import com.wds.storage.bt.BtFrameCodec
import com.wds.storage.bt.BtSession
import com.wds.storage.database.DeviceDao
import com.wds.storage.network.Frames
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.rendezvous.PeerDialer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException

/** Máy kia từ chối hoặc không đáp ứng được; [code] là `reason` trong `rc_denied` hoặc mã nội bộ. */
class RcException(val code: String) : IOException(code)

/** Phía điều khiển: mở phiên tới một thiết bị đã ghép nối (LAN, đục NAT hoặc relay qua [PeerDialer]). */
class RemoteControlClient(
    private val dialer: PeerDialer,
    private val deviceDao: DeviceDao,
    private val bt: BtAssist? = null,
) {
    suspend fun open(deviceId: String, mode: String = "video"): RcSession {
        val d = deviceDao.get(deviceId) ?: throw RcException("unknown_device")
        val conn = dialer.connect(d)
        // Bluetooth side link: only for screen video, only when the owner enabled it and the phone can do it.
        val wantBt = mode == "video" && bt?.available() == true
        try {
            val reply = withContext(Dispatchers.IO) {
                conn.send(jsonOf("t" to "rc_open", "mode" to mode).apply { if (wantBt) put("bt", true) })
                conn.receive()
            }
            when (reply.optString("t")) {
                "rc_ok" -> Unit
                "rc_denied" -> throw RcException(reply.optString("reason", "denied"))
                "error" -> throw RcException(reply.optString("reason", "error"))
                else -> throw RcException("protocol")
            }
            // The other phone answers with a session secret only if ITS owner enabled Bluetooth too; otherwise plain Wi-Fi.
            val btSession = if (wantBt) BtSession.parse(reply.optJSONObject("bt")) else null
            conn.setTimeout(if (btSession != null) Rc.MULTI_READ_TIMEOUT_MS else Rc.CLIENT_READ_TIMEOUT_MS)
            return RcSession(
                conn, reply.optInt("w"), reply.optInt("h"), reply.optString("mode", "video"),
                btSession, if (btSession != null) bt else null, d.fingerprint.orEmpty(),
            )
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }
}

/**
 * Một phiên điều khiển đang mở. Mỗi chiều chỉ có đúng một bên ghi: [pump] ghi JSON (lấy từ hàng đợi [send]) và đọc khung.
 *
 * Với Bluetooth bên cạnh Wi-Fi ([btSession] != null): Wi-Fi vẫn là đường chính. Bluetooth được nối nền; hai đường đều có nhịp `hb`.
 * Máy kia báo `path:bt:<epoch>` / `path:wifi:<epoch>` khi đổi đường hình; ta chỉ nhận hình/tiếng từ đường đang hoạt động, còn
 * cảm ứng/phím đi theo đường đang hoạt động (hoặc Bluetooth khi Wi-Fi im quá [Rc.WIFI_STALL_MS]).
 */
class RcSession internal constructor(
    private val conn: PeerConnection,
    val width: Int,
    val height: Int,
    /** "video" (ghi màn hình) hoặc "tree" (khung dây) — theo `rc_ok` của máy kia. */
    val mode: String = "video",
    private val btSession: BtSession? = null,
    private val btAssist: BtAssist? = null,
    private val peerFp: String = "",
) : Closeable {
    private val outgoing = Channel<JSONObject>(Channel.UNLIMITED)
    private val btOutgoing = Channel<JSONObject>(Channel.UNLIMITED)
    private val multi get() = btSession != null && btAssist != null

    /** Nhận mỗi ảnh chụp cây giao diện ở chế độ khung dây; gọi từ luồng đọc mạng. */
    @Volatile var onTree: ((RcTree) -> Unit)? = null

    /**
     * Thông báo trạng thái từ máy kia ([Rc.PKT_NOTE], vd `screen:off`, `path:bt:3`) và từ chính phiên này
     * (`bt:on` khi nối được Bluetooth, `bt:failed` khi không nối được); gọi từ luồng đọc mạng.
     */
    @Volatile var onNote: ((String) -> Unit)? = null

    // ---- trạng thái đa đường (chỉ dùng khi [multi])
    @Volatile private var bt: BtChannel? = null
    @Volatile private var onBt = false
    @Volatile private var epoch = 0
    @Volatile private var lastWifiRxAt = SystemClock.uptimeMillis()
    @Volatile private var lastAnyRxAt = SystemClock.uptimeMillis()
    private val rxLock = Any()
    /** Bộ ghép khung dùng lại: tránh ByteArrayOutputStream (tự nhân đôi mảng khi đầy + chép thêm lần nữa ở toByteArray). */
    private val asm = FrameAssembler()
    private var asmKey = false
    private var asmOk = false

    /** Không chặn; có thể gọi từ luồng giao diện. */
    fun send(msg: JSONObject) {
        if (useBtForSend()) btOutgoing.trySend(msg) else outgoing.trySend(msg)
    }

    /** Input goes over Bluetooth while it carries the stream, or while Wi-Fi has gone silent and Bluetooth is up. */
    private fun useBtForSend(): Boolean =
        bt != null && (onBt || SystemClock.uptimeMillis() - lastWifiRxAt > Rc.WIFI_STALL_MS)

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
                    val pingEvery = if (multi) Rc.PATH_HB_MS else Rc.CLIENT_PING_MS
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
                            val ack = jsonOf("t" to "ack", "b" to rx, "e" to epoch)
                            if (onBt) btOutgoing.trySend(ack) else { conn.send(ack); lastSentAt = now }
                            acked = rx
                            lastAckAt = now
                        } else if (now - lastSentAt >= pingEvery) {
                            // Always on Wi-Fi too, even while Bluetooth carries the stream: the host decides to return to Wi-Fi from this.
                            conn.send(jsonOf("t" to if (multi) "hb" else "ping"))
                            lastSentAt = now
                        }
                    }
                } catch (e: IOException) {
                    // Socket đã đóng; luồng đọc sẽ báo.
                } finally {
                    conn.close()
                }
            }
            val btJob = if (multi) launch { btLoop(player) } else null
            val dog = if (multi) launch { watchdog() } else null
            try {
                readFrames(player)
            } finally {
                writer.cancel()
                btJob?.cancel()
                dog?.cancel()
                close()
            }
        }
    }

    /** Wi-Fi reads have a long timeout in multi-path mode, so end the session ourselves when NEITHER path delivers anything. */
    private suspend fun watchdog() {
        while (true) {
            delay(1_000)
            if (SystemClock.uptimeMillis() - lastAnyRxAt > Rc.CLIENT_READ_TIMEOUT_MS) {
                conn.close()
                bt?.close()
                return
            }
        }
    }

    /** Connects Bluetooth in the background (the session is already usable over Wi-Fi), then pumps it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun btLoop(player: RcPlayer) {
        val session = btSession ?: return
        val assist = btAssist ?: return
        val ch = assist.connect(peerFp, session, BT_CONNECT_MS)
        if (ch == null) {
            onNote?.invoke("bt:failed")
            return
        }
        bt = ch
        onNote?.invoke("bt:on")
        coroutineScope {
            val w = launch(Dispatchers.IO) {
                try {
                    var lastHb = 0L
                    while (true) {
                        val r = select<ChannelResult<JSONObject>?> {
                            btOutgoing.onReceiveCatching { it }
                            onTimeout(Rc.PATH_HB_MS) { null }
                        }
                        if (r != null) {
                            if (r.isClosed) break
                            r.getOrNull()?.let { ch.sendJson(it) }
                        }
                        val now = SystemClock.uptimeMillis()
                        if (now - lastHb >= Rc.PATH_HB_MS) {
                            ch.sendJson(jsonOf("t" to "hb"))
                            lastHb = now
                        }
                    }
                } catch (e: IOException) {
                    ch.close()
                }
            }
            try {
                while (true) {
                    val (kind, data) = ch.receive()
                    if (kind == BtFrameCodec.KIND_PACKET && data.isNotEmpty()) {
                        val end = handlePacket(player, data, data.size, true)
                        if (end != null) { conn.close(); break }
                    }
                }
            } catch (e: IOException) {
                // link lost
            } finally {
                w.cancel()
                ch.close()
                bt = null
                synchronized(rxLock) { if (onBt) { onBt = false; asm.reset(); asmOk = false } } // listen to Wi-Fi again
            }
        }
    }

    private fun readFrames(player: RcPlayer): String {
        val buf = ByteArray(Frames.SIZE)
        try {
            while (true) {
                val n = conn.receiveFrame(buf)
                if (n == 0) return "ended"
                handlePacket(player, buf, n, false)?.let { return it }
            }
        } catch (e: IOException) {
            return if (closed) "closed" else "disconnected"
        }
    }

    /** One packet from either path. Returns the end reason for [Rc.PKT_END], else null. */
    private fun handlePacket(player: RcPlayer, buf: ByteArray, n: Int, viaBt: Boolean): String? {
        val now = SystemClock.uptimeMillis()
        lastAnyRxAt = now
        if (!viaBt) lastWifiRxAt = now
        when (buf[0].toInt()) {
            Rc.PKT_PING -> return null
            Rc.PKT_END -> return String(buf, 1, n - 1, Charsets.UTF_8).ifEmpty { "ended" }
            Rc.PKT_NOTE -> {
                if (n > 1) onNoteReceived(String(buf, 1, n - 1, Charsets.UTF_8))
                return null
            }
        }
        // Picture and sound only from the path the host says is active; stragglers from the other path are dropped.
        if (viaBt != onBt) return null
        synchronized(rxLock) {
            received += n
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
                            // Khung một phần (đa số) đi thẳng bằng đúng một lần sao chép; không giữ mảng trung gian.
                            player.onVideoUnit(asmKey, asm.takeCopy())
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
                else -> Unit
            }
            Unit
        }
        return null
    }

    /** `path:<bt|wifi>:<epoch>` switches the active path (only the newest epoch counts; the host may send it on both paths). */
    private fun onNoteReceived(note: String) {
        if (note.startsWith("path:")) {
            val parts = note.split(':')
            val ep = parts.getOrNull(2)?.toIntOrNull() ?: return
            synchronized(rxLock) {
                if (ep <= epoch) return
                epoch = ep
                onBt = parts[1] == "bt"
                received = 0 // the host restarted its byte book for the new path
                asm.reset()
                asmOk = false
            }
        }
        onNote?.invoke(note)
    }

    /** Bộ ghép các phần của một khung hình vào một mảng dùng lại; chỉ cấp phát đúng cỡ khung khi giao cho bộ giải mã. */
    private class FrameAssembler {
        private var data = ByteArray(256 * 1024)
        private var size = 0

        fun reset() { size = 0 }

        fun write(src: ByteArray, off: Int, len: Int) {
            if (size + len > data.size) data = data.copyOf(maxOf(data.size * 2, size + len))
            System.arraycopy(src, off, data, size, len)
            size += len
        }

        fun takeCopy(): ByteArray = data.copyOfRange(0, size)
    }

    private fun readInt(a: ByteArray, off: Int): Int =
        ((a[off].toInt() and 0xFF) shl 24) or ((a[off + 1].toInt() and 0xFF) shl 16) or
            ((a[off + 2].toInt() and 0xFF) shl 8) or (a[off + 3].toInt() and 0xFF)

    @Volatile private var closed = false

    /** Tổng byte khung dữ liệu đã nhận từ đường đang hoạt động (trừ ping/ghi chú/kết thúc); gửi lại máy kia trong tin ack. */
    @Volatile private var received = 0L

    /** "wifi" | "wifi+bt" (Bluetooth đang chờ) | "bt" — cho giao diện. */
    val linkState: String get() = if (onBt) "bt" else if (bt != null) "wifi+bt" else "wifi"

    private companion object {
        const val ACK_MS = 100L
        const val BT_CONNECT_MS = 20_000L
    }

    /** Đóng phiên (gọi từ luồng bất kỳ). */
    override fun close() {
        closed = true
        runCatching { outgoing.trySend(jsonOf("t" to "bye")) }
        runCatching { btOutgoing.trySend(jsonOf("t" to "bye")) }
        outgoing.close()
        btOutgoing.close()
        bt?.close()
        conn.close()
    }
}
