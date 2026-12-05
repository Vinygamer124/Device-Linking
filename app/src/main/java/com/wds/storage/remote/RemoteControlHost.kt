package com.wds.storage.remote

import com.wds.storage.device.SettingsStore
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.priv.ShizukuGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import android.os.Process
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phía bị điều khiển. Chỉ phục vụ khi đủ cả ba điều kiện do chủ máy tự bật trên máy này:
 *  1. thiết bị gọi nằm trong danh sách được phép điều khiển (mặc định rỗng);
 *  2. đang chia sẻ màn hình (người dùng đã bấm đồng ý hộp thoại ghi màn hình của hệ thống);
 *  3. có đường chèn cảm ứng: dịch vụ trợ năng đang chạy, HOẶC chủ máy đã bật công tắc Shizuku và Shizuku sẵn sàng
 *     (đường Shizuku được ưu tiên; mất nó giữa phiên thì tự rơi về trợ năng nếu có).
 * Chế độ khung dây (mode "tree") thay điều kiện 2 bằng công tắc [treeSharing] do chủ máy bật: không ghi màn hình,
 * chỉ gửi chữ + vị trí các phần tử đọc qua trợ năng.
 * Tại một thời điểm chỉ một thiết bị điều khiển. Tắt chia sẻ màn hình, bỏ quyền thiết bị đó, hoặc tắt trợ năng
 * đều chấm dứt phiên ngay.
 */
class RemoteControlHost(private val settings: SettingsStore, private val priv: ShizukuGate) {
    @Volatile var capture: ScreenCapture? = null

    /** true khi dịch vụ ghi màn hình đang chạy (cho UI). */
    val sharing = MutableStateFlow(false)

    /** true khi chủ máy bật chế độ khung dây (không ghi màn hình; chỉ gửi cây giao diện). Chỉ giữ trong bộ nhớ. */
    val treeSharing = MutableStateFlow(false)

    @Volatile private var lastInputAt = 0L

    /** Tên thiết bị đang điều khiển máy này, null nếu không có. */
    val activeController = MutableStateFlow<String?>(null)

    private val busy = AtomicBoolean(false)

    /** Thông báo trạng thái gửi cho bên điều khiển ([Rc.PKT_NOTE]); chỉ luồng ghi mới được ghi ra socket nên xếp hàng ở đây. */
    private val notes = java.util.concurrent.ConcurrentLinkedQueue<String>()

    suspend fun serve(conn: PeerConnection, controllerFp: String, controllerName: String, mode: String = "video") {
        if (mode == "tree") {
            serveTree(conn, controllerFp, controllerName)
            return
        }
        val cap = capture
        val svc = RemoteAccessibilityService.instance
        val reason = when {
            controllerFp !in settings.remoteAllowed.value -> "not_allowed"
            cap == null || !cap.alive -> "not_sharing"
            svc == null && priv.input() == null -> "no_accessibility"
            else -> null
        }
        if (reason != null || cap == null) {
            conn.send(jsonOf("t" to "rc_denied", "reason" to (reason ?: "unavailable")))
            return
        }
        if (!busy.compareAndSet(false, true)) {
            conn.send(jsonOf("t" to "rc_denied", "reason" to "busy"))
            return
        }
        try {
            val (w, h) = cap.size.value
            conn.send(jsonOf("t" to "rc_ok", "w" to w, "h" to h))
            conn.setTimeout(Rc.HOST_READ_TIMEOUT_MS)
            conn.setSendBuffer(128 * 1024)
            notes.clear()
            activeController.value = controllerName
            cap.addViewer()
            try {
                coroutineScope {
                    val writer = launch(Dispatchers.IO) { writeLoop(conn, cap) }
                    try {
                        readLoop(conn, cap, controllerFp)
                    } finally {
                        writer.cancel()
                        conn.close() // mở khóa luồng ghi đang chặn trên socket
                    }
                }
            } finally {
                cap.removeViewer()
            }
        } catch (e: IOException) {
            // Bên điều khiển đóng kết nối, rớt mạng hoặc quá hạn: phiên kết thúc bình thường.
        } finally {
            priv.restoreScreen()
            cancelInput()
            activeController.value = null
            busy.set(false)
        }
    }

    private suspend fun serveTree(conn: PeerConnection, controllerFp: String, controllerName: String) {
        val svc = RemoteAccessibilityService.instance
        val reason = when {
            controllerFp !in settings.remoteAllowed.value -> "not_allowed"
            !treeSharing.value -> "tree_off"
            svc == null -> "no_accessibility"
            else -> null
        }
        if (reason != null || svc == null) {
            conn.send(jsonOf("t" to "rc_denied", "reason" to (reason ?: "unavailable")))
            return
        }
        if (!busy.compareAndSet(false, true)) {
            conn.send(jsonOf("t" to "rc_denied", "reason" to "busy"))
            return
        }
        try {
            val (w, h) = realScreenSize(svc)
            conn.send(jsonOf("t" to "rc_ok", "w" to w, "h" to h, "mode" to "tree"))
            conn.setTimeout(Rc.HOST_READ_TIMEOUT_MS)
            activeController.value = controllerName
            coroutineScope {
                val writer = launch(Dispatchers.IO) { treeWriteLoop(conn, svc, controllerFp) }
                try {
                    treeReadLoop(conn, svc, controllerFp)
                } finally {
                    writer.cancel()
                    conn.close() // mở khóa luồng ghi đang chặn trên socket
                }
            }
        } catch (e: IOException) {
            // Bên điều khiển đóng kết nối, rớt mạng hoặc quá hạn: phiên kết thúc bình thường.
        } finally {
            cancelInput()
            activeController.value = null
            busy.set(false)
        }
    }

    /** Đọc cây giao diện liên tục, chỉ gửi khi có thay đổi; đọc càng chậm thì nghỉ càng lâu để không làm nặng app kia. */
    private suspend fun treeWriteLoop(conn: PeerConnection, svc: RemoteAccessibilityService, fp: String) {
        var last = ""
        var lastSentAt = SystemClock.uptimeMillis()
        try {
            while (true) {
                if (!treeSharing.value || fp !in settings.remoteAllowed.value || RemoteAccessibilityService.instance == null) {
                    sendPacket(conn, Rc.PKT_END, "capture_stopped")
                    return
                }
                val t0 = SystemClock.uptimeMillis()
                val snap = svc.snapshotTree()
                val now = SystemClock.uptimeMillis()
                if (snap != null && snap != last) {
                    sendPacket(conn, Rc.PKT_TREE, snap)
                    last = snap
                    lastSentAt = now
                } else if (now - lastSentAt >= Rc.HOST_KEEPALIVE_MS) {
                    sendPacket(conn, Rc.PKT_PING, "")
                    lastSentAt = now
                }
                val base = if (now - lastInputAt < 800L) 120L else 350L
                delay(maxOf(base, (now - t0) * 2))
            }
        } catch (e: IOException) {
            // Socket đã đóng.
        } finally {
            conn.close() // báo cho luồng đọc dừng lại
        }
    }

    private fun treeReadLoop(conn: PeerConnection, svc: RemoteAccessibilityService, fp: String) {
        while (true) {
            val m = conn.receive()
            if (!treeSharing.value || fp !in settings.remoteAllowed.value || RemoteAccessibilityService.instance == null) return
            when (m.optString("t")) {
                "touch" -> {
                    lastInputAt = SystemClock.uptimeMillis()
                    routeTouch(m.optString("a"), m.optInt("p", 0), m.optDouble("x"), m.optDouble("y"), m.optLong("ts"))
                }
                "key" -> {
                    lastInputAt = SystemClock.uptimeMillis()
                    routeKey(m.optString("k"))
                }
                "text" -> {
                    lastInputAt = SystemClock.uptimeMillis()
                    svc.edit(m.optString("s"), m.optInt("bs"))
                }
                "bye" -> return
                else -> Unit // ack, ping, quality, audio, idr: không dùng ở chế độ khung dây
            }
        }
    }

    private suspend fun writeLoop(conn: PeerConnection, cap: ScreenCapture) {
        // Luồng gửi mạng chạy ưu tiên cao: ra nền vẫn không bị nhường CPU cho tác vụ khác.
        val oldPrio = Process.getThreadPriority(Process.myTid())
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        try {
            var lastSendAt = SystemClock.uptimeMillis()
            while (true) {
                drainNotes(conn)?.let { lastSendAt = it }
                val r = withTimeoutOrNull(NOTE_POLL_MS) { cap.out.receiveCatching() }
                val now = SystemClock.uptimeMillis()
                if (r == null) {
                    if (now - lastSendAt >= Rc.HOST_KEEPALIVE_MS) {
                        sendPacket(conn, Rc.PKT_PING, "")
                        lastSendAt = now
                    }
                } else if (r.isClosed) {
                    sendPacket(conn, Rc.PKT_END, "capture_stopped")
                    return
                } else {
                    val u = r.getOrNull() ?: continue
                    cap.onDequeued(u)
                    for (p in u.parts) conn.sendFrame(p, 0, p.size)
                    conn.flush()
                    cap.onSent(u)
                    lastSendAt = SystemClock.uptimeMillis()
                }
            }
        } catch (e: IOException) {
            // Socket đã đóng.
        } finally {
            runCatching { Process.setThreadPriority(oldPrio) }
            conn.close() // báo cho luồng đọc dừng lại
        }
    }

    private fun sendPacket(conn: PeerConnection, type: Int, text: String) {
        val body = text.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(1 + body.size)
        pkt[0] = type.toByte()
        System.arraycopy(body, 0, pkt, 1, body.size)
        conn.sendFrame(pkt, 0, pkt.size)
        conn.flush()
    }

    private fun readLoop(conn: PeerConnection, cap: ScreenCapture, fp: String) {
        while (true) {
            val m = conn.receive()
            // Chủ máy tắt chia sẻ hoặc thu hồi quyền giữa chừng thì dừng ngay.
            if (!cap.alive || fp !in settings.remoteAllowed.value || !inputAvailable()) return
            when (m.optString("t")) {
                "touch" -> routeTouch(m.optString("a"), m.optInt("p", 0), m.optDouble("x"), m.optDouble("y"), m.optLong("ts"))
                "key" -> routeKey(m.optString("k"))
                "text" -> RemoteAccessibilityService.instance?.edit(m.optString("s"), m.optInt("bs"))
                "screen" -> handleScreen(m.optBoolean("off"))
                "quality" -> cap.setQuality(RcQuality.byId(m.optString("q")))
                "idr" -> cap.requestKeyFrame()
                "ack" -> cap.onAck(m.optLong("b"))
                "audio" -> cap.setAudioEnabled(m.optBoolean("on", true))
                "bye" -> return
                else -> Unit // "ping" và tin lạ: bỏ qua
            }
        }
    }

    /** Gửi các thông báo đang chờ; trả thời điểm gửi gần nhất, hoặc null nếu không có gì. */
    private fun drainNotes(conn: PeerConnection): Long? {
        var sent: Long? = null
        while (true) {
            val n = notes.poll() ?: break
            sendPacket(conn, Rc.PKT_NOTE, n)
            sent = SystemClock.uptimeMillis()
        }
        return sent
    }

    /**
     * Bên điều khiển xin tắt/bật màn hình vật lý máy này. Chỉ chạy khi chủ máy đã bật công tắc riêng và Shizuku sẵn sàng;
     * còn lại báo `screen:denied`. Bật lại thì luôn được phép. Kết quả báo về qua [notes].
     */
    private fun handleScreen(off: Boolean) {
        if (off && priv.screenService() == null) {
            notes.add("screen:denied")
            return
        }
        priv.setScreenOff(off) { ok ->
            notes.add(if (ok) (if (off) "screen:off" else "screen:on") else "screen:error")
        }
    }

    /** Còn ít nhất một đường chèn cảm ứng: trợ năng, hoặc Shizuku (đã được chủ máy đồng ý và đang sống). */
    private fun inputAvailable(): Boolean = RemoteAccessibilityService.instance != null || priv.input() != null

    /**
     * Chạm: ưu tiên Shizuku (MotionEvent thật, không hàng đợi gesture), lỗi Binder hoặc không có thì rơi về trợ năng.
     * Mỗi sự kiện đều hỏi lại [ShizukuGate.input] nên tắt công tắc đồng thuận có hiệu lực ngay.
     */
    private fun routeTouch(action: String, slot: Int, nx: Double, ny: Double, ts: Long) {
        if (nx.isNaN() || ny.isNaN()) return
        val p = priv.input()
        if (p != null) {
            val code = when (action) {
                "down" -> 0
                "move" -> 1
                "up" -> 2
                "cancel" -> 3
                else -> return
            }
            try {
                p.touch(code, slot, nx.toFloat(), ny.toFloat())
                return
            } catch (_: Exception) {
                // Dịch vụ vừa chết: để trợ năng nhận phần còn lại.
            }
        }
        RemoteAccessibilityService.instance?.touch(action, slot, nx, ny, ts)
    }

    private fun routeKey(name: String) {
        val code = when (name) {
            "back" -> 4
            "home" -> 3
            "recents" -> 187
            else -> -1 // notifications/quick chỉ có đường trợ năng
        }
        val p = priv.input()
        if (code > 0 && p != null) {
            try {
                p.key(code)
                return
            } catch (_: Exception) {
            }
        }
        RemoteAccessibilityService.instance?.key(name)
    }

    /** Hết phiên: nhả mọi ngón ở cả hai đường, tránh kẹt một ngón đang giữ trên máy này. */
    private fun cancelInput() {
        priv.cancelInput()
        RemoteAccessibilityService.instance?.cancelTouch()
    }

    private companion object {
        /** Chu kỳ luồng ghi kiểm tra hàng đợi thông báo khi không có khung hình mới (màn hình tĩnh). */
        const val NOTE_POLL_MS = 400L
    }
}
