package com.wds.storage.remote

import android.os.Process
import android.os.SystemClock
import com.wds.storage.bt.BtAssist
import com.wds.storage.bt.SecureChannel
import com.wds.storage.bt.TcpAssist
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Máy kia từ chối hoặc không đáp ứng được; [code] là `reason` trong `rc_denied` hoặc mã nội bộ. */
class RcException(val code: String) : IOException(code)

/** Phía điều khiển: mở phiên tới một thiết bị đã ghép nối (LAN, đục NAT hoặc relay qua [PeerDialer]). */
class RemoteControlClient(
    private val dialer: PeerDialer,
    private val deviceDao: DeviceDao,
    private val bt: BtAssist? = null,
    private val tcp: TcpAssist? = null,
) {
    suspend fun open(deviceId: String, mode: String = "video"): RcSession {
        val d = deviceDao.get(deviceId) ?: throw RcException("unknown_device")
        val conn = dialer.connect(d)
        // Side links (Bluetooth / LAN / USB): only for screen video, only when the owner enabled at least one kind on this phone.
        val wantBt = mode == "video" && (bt?.available() == true || tcp?.available() == true)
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
            // The other phone answers with a session secret only if ITS owner enabled a side link too; otherwise the main stream only.
            val btSession = if (wantBt) BtSession.parse(reply.optJSONObject("bt")) else null
            conn.setTimeout(if (btSession != null) Rc.MULTI_READ_TIMEOUT_MS else Rc.CLIENT_READ_TIMEOUT_MS)
            return RcSession(
                conn, reply.optInt("w"), reply.optInt("h"), reply.optString("mode", "video"),
                btSession, if (btSession != null) bt else null, if (btSession != null) tcp else null, d.fingerprint.orEmpty(),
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
 * Với các đường phụ bên cạnh Wi-Fi ([btSession] != null): Wi-Fi vẫn là đường chính. Bluetooth và mỗi địa chỉ TCP chung mạng con được nối nền
 * và tự nối lại khi rớt; mọi đường đều có nhịp `hb`. Máy kia báo `path:<tên đường>:<epoch>` / `path:wifi:<epoch>` khi đổi đường hình; ta chỉ
 * nhận hình/tiếng từ đường đang hoạt động, còn cảm ứng/phím đi theo đường đang hoạt động (hoặc đường phụ tốt nhất khi Wi-Fi im quá [Rc.WIFI_STALL_MS]).
 */
class RcSession internal constructor(
    private val conn: PeerConnection,
    val width: Int,
    val height: Int,
    /** "video" (ghi màn hình) hoặc "tree" (khung dây) — theo `rc_ok` của máy kia. */
    val mode: String = "video",
    private val btSession: BtSession? = null,
    private val btAssist: BtAssist? = null,
    private val tcpAssist: TcpAssist? = null,
    private val peerFp: String = "",
) : Closeable {
    private val outgoing = Channel<JSONObject>(Channel.UNLIMITED)
    private val multi get() = btSession != null

    /** Nhận mỗi ảnh chụp cây giao diện ở chế độ khung dây; gọi từ luồng đọc mạng. */
    @Volatile var onTree: ((RcTree) -> Unit)? = null

    /**
     * Thông báo trạng thái từ máy kia ([Rc.PKT_NOTE], vd `screen:off`, `path:bt:3`) và từ chính phiên này
     * (`link:on:<bt|lan|usb>` mỗi khi một đường phụ nối được, `link:failed` khi sau 20 giây chưa có đường nào; `path:<wifi|bt|lan|usb>:<epoch>`
     * khi luồng đổi đường); gọi từ luồng đọc mạng.
     */
    @Volatile var onNote: ((String) -> Unit)? = null

    // ---- trạng thái đa đường (chỉ dùng khi [multi])
    /** One live side link plus the queue of messages waiting to go out over it. */
    private class Side(val ch: SecureChannel) {
        val out = Channel<JSONObject>(Channel.UNLIMITED)
    }

    private val sides = CopyOnWriteArrayList<Side>()

    /** Which path the host says carries picture and sound: "wifi" (the main stream) or a side link's [SecureChannel.id]. */
    @Volatile private var activeId = WIFI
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
        val side = sideForSend()
        if (side != null) side.out.trySend(msg) else outgoing.trySend(msg)
    }

    private fun activeSide(): Side? =
        if (activeId == WIFI) null else sides.firstOrNull { it.ch.id == activeId && !it.ch.closed }

    private fun bestSide(): Side? = sides.filter { !it.ch.closed }.minByOrNull { it.ch.priority }

    /** Input goes over the active side link, or over the best one while the main stream has gone silent. */
    private fun sideForSend(): Side? {
        if (sides.isEmpty()) return null
        activeSide()?.let { return it }
        return if (SystemClock.uptimeMillis() - lastWifiRxAt > Rc.WIFI_STALL_MS) bestSide() else null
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
                            val side = activeSide()
                            if (side != null) side.out.trySend(ack) else { conn.send(ack); lastSentAt = now }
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
            val btJob = if (multi) launch { sideManager(player) } else null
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
                sides.forEach { it.ch.close() }
                return
            }
        }
    }

    /**
     * Brings up every side link in the background (the session is already usable over the main stream) and keeps them up:
     * one dial loop per host address we share a subnet with (Wi-Fi LAN, USB cable, hotspot, Ethernet), re-dialing with
     * back-off whenever one drops, plus Bluetooth (a few attempts, it needs the radio).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun sideManager(player: RcPlayer) {
        val session = btSession ?: return
        coroutineScope {
            val bta = btAssist
            if (session.bt && bta != null && bta.available()) launch(Dispatchers.IO) {
                var failures = 0
                while (isActive && !closed && failures < BT_MAX_FAILURES) {
                    val ch = bta.connect(peerFp, session, BT_CONNECT_MS)
                    if (ch == null) {
                        failures++
                        delay(3_000)
                        continue
                    }
                    failures = 0
                    ch.id = "bt"
                    runSide(player, ch)
                    delay(1_000)
                }
            }
            val ta = tcpAssist
            if (ta != null && ta.available() && session.tcpPort > 0) {
                for (ip in ta.reachable(session.tcpIps)) launch(Dispatchers.IO) {
                    var backoff = 1_000L
                    while (isActive && !closed) {
                        val ch = ta.connect(ip, session.tcpPort, session.key)
                        if (ch == null) {
                            delay(backoff)
                            backoff = minOf(backoff * 2, 8_000L)
                            continue
                        }
                        backoff = 1_000L
                        runSide(player, ch)
                        delay(500)
                    }
                }
            }
            launch {
                delay(BT_CONNECT_MS)
                if (sides.isEmpty()) onNote?.invoke("link:failed")
            }
        }
    }

    /** One side link for its whole life: writer for what we send, reader for what the host sends. Returns when the link is gone. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun runSide(player: RcPlayer, ch: SecureChannel) {
        val side = Side(ch)
        sides.filter { it.ch.id == ch.id }.forEach { it.ch.close(); sides.remove(it) } // a re-dialed link replaces its stale twin
        sides.add(side)
        onNote?.invoke("link:on:${ch.kind}")
        coroutineScope {
            val w = launch(Dispatchers.IO) {
                try {
                    var lastHb = 0L
                    while (true) {
                        val r = select<ChannelResult<JSONObject>?> {
                            side.out.onReceiveCatching { it }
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
                        val end = handlePacket(player, data, data.size, ch.id)
                        if (end != null) { conn.close(); break }
                    }
                }
            } catch (e: IOException) {
                // link lost
            } finally {
                w.cancel()
                ch.close()
                side.out.close()
                sides.remove(side)
                // The host was sending picture over this link: listen to the main stream again until it announces another path.
                synchronized(rxLock) { if (activeId == ch.id) { activeId = WIFI; asm.reset(); asmOk = false } }
            }
        }
    }

    private fun readFrames(player: RcPlayer): String {
        val buf = ByteArray(Frames.SIZE)
        try {
            while (true) {
                val n = conn.receiveFrame(buf)
                if (n == 0) return "ended"
                handlePacket(player, buf, n, WIFI)?.let { return it }
            }
        } catch (e: IOException) {
            return if (closed) "closed" else "disconnected"
        }
    }

    /** One packet from either path. Returns the end reason for [Rc.PKT_END], else null. */
    private fun handlePacket(player: RcPlayer, buf: ByteArray, n: Int, via: String): String? {
        val now = SystemClock.uptimeMillis()
        lastAnyRxAt = now
        if (via == WIFI) lastWifiRxAt = now
        when (buf[0].toInt()) {
            Rc.PKT_PING -> return null
            Rc.PKT_END -> return String(buf, 1, n - 1, Charsets.UTF_8).ifEmpty { "ended" }
            Rc.PKT_NOTE -> {
                if (n > 1) onNoteReceived(String(buf, 1, n - 1, Charsets.UTF_8))
                return null
            }
        }
        // Picture and sound only from the path the host says is active; stragglers from the other paths are dropped.
        if (via != activeId) return null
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

    /**
     * `path:<wifi|link id>:<epoch>` switches the active path (only the newest epoch counts; the host may send it on several
     * paths). The UI is told `path:<wifi|bt|lan|usb>:<epoch>` so it can name the link without knowing ids.
     */
    private fun onNoteReceived(note: String) {
        if (note.startsWith("path:")) {
            val parts = note.split(':')
            val ep = parts.getOrNull(2)?.toIntOrNull() ?: return
            val id = parts.getOrNull(1) ?: return
            synchronized(rxLock) {
                if (ep <= epoch) return
                epoch = ep
                activeId = id
                received = 0 // the host restarted its byte book for the new path
                asm.reset()
                asmOk = false
            }
            val kind = if (id == WIFI) WIFI else sides.firstOrNull { it.ch.id == id }?.ch?.kind ?: "lan"
            onNote?.invoke("path:$kind:$ep")
            return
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

    /** "wifi" | "wifi+<kinds of the standby side links>" | the kind of the side link carrying the stream — cho giao diện. */
    val linkState: String
        get() = activeSide()?.ch?.kind
            ?: if (sides.isNotEmpty()) "wifi+" + sides.map { it.ch.kind }.distinct().joinToString("+") else WIFI

    private companion object {
        const val ACK_MS = 100L
        const val WIFI = "wifi"
        const val BT_CONNECT_MS = 20_000L
        const val BT_MAX_FAILURES = 3
    }

    /** Đóng phiên (gọi từ luồng bất kỳ). */
    override fun close() {
        closed = true
        runCatching { outgoing.trySend(jsonOf("t" to "bye")) }
        sides.forEach { runCatching { it.out.trySend(jsonOf("t" to "bye")) } }
        outgoing.close()
        sides.forEach { it.out.close(); it.ch.close() }
        conn.close()
    }
}
