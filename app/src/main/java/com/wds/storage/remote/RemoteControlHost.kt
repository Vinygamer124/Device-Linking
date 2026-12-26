package com.wds.storage.remote

import com.wds.storage.security.OwnerAlerts
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.wds.storage.bt.BtAssist
import com.wds.storage.bt.SecureChannel
import com.wds.storage.bt.TcpAssist
import com.wds.storage.bt.BtFrameCodec
import com.wds.storage.bt.BtSession
import com.wds.storage.device.SettingsStore
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.priv.ShizukuGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import com.wds.storage.remote.CapturePolicy.Action
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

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
 *
 * Ngoài phiên điều khiển, thiết bị được phép còn gửi được yêu cầu nhẹ "screen_set" (bật/tắt màn hình ngay từ thẻ thiết bị);
 * trạng thái màn hình đi kèm mỗi lần máy kia hỏi "status" ([screenMode], [canTurnScreenOff]).
 * Trong phiên còn có: khoá cảm ứng vật lý (Shizuku) và tắt loa máy này để chỉ bên xem nghe ([HostMute]).
 */
class RemoteControlHost(
    app: Context,
    private val settings: SettingsStore,
    private val priv: ShizukuGate,
    private val mute: HostMute,
    private val bt: BtAssist,
    private val tcp: TcpAssist,
) {
    private val appCtx = app.applicationContext
    private val power = app.applicationContext.getSystemService(PowerManager::class.java)

    @Volatile var capture: ScreenCapture? = null

    /** true khi dịch vụ ghi màn hình đang chạy (cho UI). */
    val sharing = MutableStateFlow(false)

    /** true khi chủ máy bật chế độ khung dây (không ghi màn hình; chỉ gửi cây giao diện). Chỉ giữ trong bộ nhớ. */
    val treeSharing = MutableStateFlow(false)

    @Volatile private var lastInputAt = 0L

    /** true khi quay đang tạm dừng (không ai thao tác / máy ngủ) để máy nguội. Cho UI và để dịch vụ quay thủ công nhả khoá CPU. */
    val capturePaused = MutableStateFlow(false)

    // ---- quay tự động (Shizuku, không hộp thoại): chỉ chạy trong lúc có thiết bị điều khiển đang kết nối
    @Volatile private var autoOwned = false
    @Volatile private var currentConn: PeerConnection? = null
    @Volatile private var activeAt = 0L
    @Volatile private var pausedForSleep = false
    private val resuming = AtomicBoolean(false)
    private var autoCpu: PowerManager.WakeLock? = null
    private var autoWifi: WifiManager.WifiLock? = null

    /** Tên thiết bị đang điều khiển máy này, null nếu không có. */
    val activeController = MutableStateFlow<String?>(null)

    private val busy = AtomicBoolean(false)

    /** true nếu phiên hiện tại đã tự tắt màn hình máy này (để hết phiên biết có cần trả lại không). */
    @Volatile private var sessionTurnedScreenOff = false

    /** Thông báo trạng thái gửi cho bên điều khiển ([Rc.PKT_NOTE]); chỉ luồng ghi mới được ghi ra socket nên xếp hàng ở đây. */
    private val notes = java.util.concurrent.ConcurrentLinkedQueue<String>()

    suspend fun serve(conn: PeerConnection, controllerFp: String, controllerName: String, mode: String = "video", btWanted: Boolean = false) {
        if (mode == "tree") {
            serveTree(conn, controllerFp, controllerName)
            return
        }
        val existing = capture?.takeIf { it.alive }
        val svc = RemoteAccessibilityService.instance
        // Chưa quay mà chủ máy đã bật quay tự động (Shizuku): máy này tự bật quay ngay lúc có thiết bị điều khiển kết nối.
        val auto = existing == null && priv.mirrorService() != null
        val reason = when {
            controllerFp !in settings.remoteAllowed.value -> "not_allowed"
            !OwnerAlerts.canNotify(appCtx) -> "notifications_off"
            existing == null && !auto -> "not_sharing"
            svc == null && priv.input() == null -> "no_accessibility"
            else -> null
        }
        if (reason != null) {
            conn.send(jsonOf("t" to "rc_denied", "reason" to reason))
            return
        }
        if (!busy.compareAndSet(false, true)) {
            conn.send(jsonOf("t" to "rc_denied", "reason" to "busy"))
            return
        }
        var tcpServer: ServerSocket? = null
        try {
            val cap = existing ?: startAutoCapture(controllerName)
            if (cap == null) {
                conn.send(jsonOf("t" to "rc_denied", "reason" to "capture_failed"))
                return
            }
            currentConn = conn
            lastInputAt = SystemClock.uptimeMillis()
            pausedForSleep = false
            resuming.set(false)
            // Quay thủ công đang tạm dừng (phiên trước hết, không ai xem): thiết bị vừa vào xem là quay tiếp.
            if (cap.paused) resumeCapture(cap)
            val (w, h) = cap.size.value
            // Bluetooth side link (opt-in on both phones): the session secret travels only inside this authenticated reply.
            // Side links (opt-in on both phones): Bluetooth and/or TCP on every shared network. The secret travels only in this reply.
            val offerBt = btWanted && bt.available()
            val ips = if (btWanted && tcp.available()) tcp.localAddresses() else emptyList()
            tcpServer = if (ips.isNotEmpty()) tcp.open() else null
            val btSession = if (offerBt || tcpServer != null) {
                BtSession.create(bt = offerBt, tcpPort = tcpServer?.localPort ?: 0, tcpIps = if (tcpServer != null) ips else emptyList())
            } else null
            val paths = btSession?.let { RcHostPaths() }
            userQuality = RcQuality.AUTO
            val okReply = jsonOf("t" to "rc_ok", "w" to w, "h" to h)
            btSession?.let { okReply.put("bt", it.toJson()) }
            conn.send(okReply)
            conn.setTimeout(if (paths != null) Rc.MULTI_READ_TIMEOUT_MS else Rc.HOST_READ_TIMEOUT_MS)
            conn.setSendBuffer(128 * 1024)
            notes.clear()
            sessionTurnedScreenOff = false
            // Báo ngay trạng thái hiện có để giao diện bên xem khớp (vd. vào lại phiên khi máy kia đang tắt màn hình).
            if (priv.screenOff.value) notes.add("screen:off")
            if (priv.touchLocked.value) notes.add("touch:locked")
            if (mute.muted.value) notes.add("mute:on")
            activeController.value = controllerName
            cap.addViewer()
            try {
                coroutineScope {
                    // Hình và âm thanh có hai luồng ghi riêng (khoá [sendLock] để mỗi lần chỉ một bên ghi vào kết nối): tiếng
                    // không phải xếp hàng sau cả loạt khung hình đang chờ, nên trễ âm giảm rõ rệt khi mạng chậm.
                    val sendLock = Mutex()
                    val writer = launch(Dispatchers.IO) {
                        if (paths == null) writeLoop(conn, cap, sendLock) else writeLoopMulti(conn, cap, sendLock, paths)
                    }
                    // Wi-Fi writer of the multi-path mode: may block when Wi-Fi stalls, which is exactly why it is separate.
                    val wifiWriter = if (paths != null) launch(Dispatchers.IO) { wifiWriteLoop(conn, cap, sendLock, paths) } else null
                    val audioWriter = launch(Dispatchers.IO) { audioLoop(conn, cap, sendLock, paths) }
                    val gov = launch(Dispatchers.Default) { governor(cap) }
                    val btJob = if (btSession != null && paths != null) launch(Dispatchers.IO) { sideSupervisor(conn, cap, controllerFp, btSession, paths, tcpServer) } else null
                    try {
                        readLoop(conn, cap, controllerFp, paths)
                    } finally {
                        writer.cancel()
                        wifiWriter?.cancel()
                        audioWriter.cancel()
                        gov.cancel()
                        btJob?.cancel()
                        // Unblock every side-link reader; a link still in its handshake sees [RcHostPaths.closed] and closes itself.
                        paths?.let { p -> p.closed = true; p.links.forEach { it.close() } }
                        runCatching { tcpServer?.close() }
                        conn.close() // mở khóa luồng ghi đang chặn trên socket
                    }
                }
            } finally {
                if (paths?.active?.lowBandwidth == true && cap.alive) cap.setQuality(userQuality) // do not leave the Bluetooth tier behind
                cap.removeViewer()
            }
        } catch (e: IOException) {
            // Bên điều khiển đóng kết nối, rớt mạng hoặc quá hạn: phiên kết thúc bình thường.
        } finally {
            runCatching { tcpServer?.close() }
            currentConn = null
            // Quay tự động chỉ sống trong phiên: hết phiên là dừng hẳn, không để quay "chờ" khi không ai xem.
            if (autoOwned) stopAutoCapture()
            // Quay thủ công vẫn sống (token đã xin) nhưng không còn ai xem: tạm dừng để khỏi mã hoá vô ích và nóng máy.
            else capture?.takeIf { it.alive && !it.paused }?.let { pauseCapture(it, false) }
            // Chỉ trả màn hình nếu CHÍNH phiên này đã tắt nó (màn hình tắt từ thẻ thiết bị thì giữ nguyên theo ý chủ máy).
            if (sessionTurnedScreenOff) priv.restoreScreen()
            sessionTurnedScreenOff = false
            priv.restoreTouch() // khoá cảm ứng chỉ có hiệu lực trong phiên
            mute.set(false) // trả loa
            cancelInput()
            activeController.value = null
            busy.set(false)
        }
    }

    private suspend fun serveTree(conn: PeerConnection, controllerFp: String, controllerName: String) {
        val svc = RemoteAccessibilityService.instance
        val reason = when {
            controllerFp !in settings.remoteAllowed.value -> "not_allowed"
            !OwnerAlerts.canNotify(appCtx) -> "notifications_off"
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
            svc.watchTree(true)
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
            runCatching { svc.watchTree(false) }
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
                if (!treeSharing.value || fp !in settings.remoteAllowed.value || RemoteAccessibilityService.instance == null || !OwnerAlerts.canNotify(appCtx)) {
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
                // Giao diện đổi là đọc ngay; không có sự kiện thì vẫn dò định kỳ. Nghỉ tối thiểu để không làm nặng app kia.
                delay(maxOf(50L, now - t0))
                withTimeoutOrNull(base) { svc.treeChanged.receive() }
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

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun writeLoop(conn: PeerConnection, cap: ScreenCapture, lock: Mutex) {
        // Luồng gửi mạng chạy ưu tiên cao: ra nền vẫn không bị nhường CPU cho tác vụ khác.
        val oldPrio = Process.getThreadPriority(Process.myTid())
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        try {
            var lastSendAt = SystemClock.uptimeMillis()
            while (true) {
                drainNotes(conn, lock)?.let { lastSendAt = it }
                // select: không bao giờ làm rơi khung hình khi hết giờ đúng lúc khung tới (withTimeoutOrNull thì có thể).
                val r = select<ChannelResult<RcUnit>?> {
                    cap.out.onReceiveCatching { it }
                    onTimeout(NOTE_POLL_MS) { null }
                }
                val now = SystemClock.uptimeMillis()
                if (r == null) {
                    if (now - lastSendAt >= Rc.HOST_KEEPALIVE_MS) {
                        lock.withLock { sendPacket(conn, Rc.PKT_PING, "") }
                        lastSendAt = now
                    }
                } else if (r.isClosed) {
                    lock.withLock { sendPacket(conn, Rc.PKT_END, "capture_stopped") }
                    return
                } else {
                    val u = r.getOrNull() ?: continue
                    cap.onDequeued(u)
                    lock.withLock {
                        for (p in u.parts) conn.sendFrame(p, 0, p.size)
                        conn.flush()
                        cap.onSent(u)
                    }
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

    /**
     * Luồng ghi riêng cho âm thanh: gói tiếng nhỏ và nhạy độ trễ nên được chen vào giữa các khung hình thay vì đứng chờ
     * sau hàng đợi video. Hàng đợi tiếng giữ tối đa vài chục gói và bỏ gói cũ nhất khi đầy (xem [ScreenCapture.audioOut]).
     */
    private suspend fun audioLoop(conn: PeerConnection, cap: ScreenCapture, lock: Mutex, paths: RcHostPaths? = null) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        try {
            while (true) {
                val u = cap.audioOut.receiveCatching().getOrNull() ?: return
                val side = paths?.active
                if (side != null) {
                    // Bluetooth has no room for audio (video and input first); a TCP side link carries it like the main stream does.
                    if (!side.carriesAudio) continue
                    try {
                        for (p in u.parts) side.sendPacket(p, 0, p.size)
                        cap.onSent(u)
                    } catch (e: IOException) {
                        side.close() // the monitor notices the dead link and moves the stream
                    }
                    continue
                }
                lock.withLock {
                    for (p in u.parts) conn.sendFrame(p, 0, p.size)
                    conn.flush()
                    cap.onSent(u)
                }
            }
        } catch (e: IOException) {
            conn.close() // báo cho luồng đọc dừng lại
        }
    }

    /** Quality the viewer asked for; restored when the stream returns from the Bluetooth tier to Wi-Fi. */
    @Volatile private var userQuality = RcQuality.AUTO

    private fun packetOf(type: Int, text: String): ByteArray {
        val body = text.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(1 + body.size)
        pkt[0] = type.toByte()
        System.arraycopy(body, 0, pkt, 1, body.size)
        return pkt
    }

    private fun controlUnit(pkt: ByteArray) = RcUnit(arrayOf(pkt), pkt.size, false)

    /**
     * Multi-path replacement of [writeLoop] (used only when a Bluetooth side link was negotiated). It never blocks on Wi-Fi:
     * video goes to a tiny queue drained by [wifiWriteLoop]; if that queue is full Wi-Fi is stalled, the unit is dropped and a
     * fresh key frame requested. While [RcHostPaths.active] is set, units go straight to that side link instead.
     */
    private suspend fun writeLoopMulti(conn: PeerConnection, cap: ScreenCapture, lock: Mutex, paths: RcHostPaths) {
        val oldPrio = Process.getThreadPriority(Process.myTid())
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        try {
            var lastPingAt = SystemClock.uptimeMillis()
            while (true) {
                drainNotesMulti(paths)
                val r = select<ChannelResult<RcUnit>?> {
                    cap.out.onReceiveCatching { it }
                    onTimeout(NOTE_POLL_MS) { null }
                }
                val now = SystemClock.uptimeMillis()
                if (r == null) {
                    if (now - lastPingAt >= Rc.PATH_HB_MS) {
                        // Wi-Fi heartbeat so the viewer can tell a quiet screen from a dead link (ignored if the queue is full).
                        paths.wifiQ.trySend(RcHostPaths.WifiItem(controlUnit(packetOf(Rc.PKT_PING, "")), false, paths.epoch))
                        lastPingAt = now
                    }
                } else if (r.isClosed) {
                    val end = packetOf(Rc.PKT_END, "capture_stopped")
                    paths.active?.let { runCatching { it.sendPacket(end, 0, end.size) } }
                    paths.wifiQ.trySend(RcHostPaths.WifiItem(controlUnit(end), false, paths.epoch))
                    delay(300) // let the Wi-Fi writer flush the end marker before the session is torn down
                    return
                } else {
                    val u = r.getOrNull() ?: continue
                    cap.onDequeued(u)
                    val side = paths.active
                    if (side != null) {
                        if (!sendUnitSide(u, cap, side)) delay(20)
                    } else if (paths.wifiQ.trySend(RcHostPaths.WifiItem(u, true, paths.epoch)).isFailure) {
                        // Wi-Fi writer is stuck: drop rather than let latency pile up; the monitor decides about Bluetooth.
                        cap.onDropped(u)
                        cap.requestKeyFrame()
                    }
                }
            }
        } catch (e: IOException) {
            // socket đã đóng
        } finally {
            runCatching { Process.setThreadPriority(oldPrio) }
            conn.close()
        }
    }

    /** The only place that writes to the Wi-Fi stream in multi-path mode. May block for a long time when Wi-Fi is dead. */
    private suspend fun wifiWriteLoop(conn: PeerConnection, cap: ScreenCapture, lock: Mutex, paths: RcHostPaths) {
        try {
            for (item in paths.wifiQ) {
                val u = item.unit
                if (item.epoch != paths.epoch && item.counted) { // queued before a path switch: stale
                    cap.onDropped(u)
                    continue
                }
                lock.withLock {
                    for (p in u.parts) conn.sendFrame(p, 0, p.size)
                    conn.flush()
                }
                if (item.counted) {
                    if (item.epoch == paths.epoch) cap.onSent(u) else cap.onDropped(u)
                }
            }
        } catch (e: IOException) {
            conn.close()
        }
    }

    private fun sendUnitSide(u: RcUnit, cap: ScreenCapture, ch: SecureChannel): Boolean {
        return try {
            for (p in u.parts) ch.sendPacket(p, 0, p.size)
            cap.onSent(u)
            true
        } catch (e: IOException) {
            cap.onDropped(u)
            ch.close() // the monitor sees the dead link and moves the stream to the next path
            false
        }
    }

    /** Status notes in multi-path mode: Bluetooth if it carries the stream, else the Wi-Fi queue; kept queued if neither accepts. */
    private fun drainNotesMulti(paths: RcHostPaths) {
        while (true) {
            val n = notes.peek() ?: return
            val pkt = packetOf(Rc.PKT_NOTE, n)
            val ok = if (paths.onSide) {
                val ch = paths.active
                ch != null && runCatching { ch.sendPacket(pkt, 0, pkt.size) }.isSuccess
            } else {
                paths.wifiQ.trySend(RcHostPaths.WifiItem(controlUnit(pkt), false, paths.epoch)).isSuccess
            }
            if (!ok) return
            notes.poll()
        }
    }

    /**
     * Brings the side links up, then watches the main stream and every side link each [MONITOR_MS]:
     *  - Bluetooth: waits once for the viewer to connect (it is a one-shot RFCOMM server);
     *  - TCP: accepts connections for the whole session, so a link that drops is simply re-dialed by the viewer;
     *  - main stream silent for [Rc.WIFI_STALL_MS] and a side link alive -> move the stream to the best live side link;
     *  - active side link died or a better one appeared (e.g. a USB cable) -> move again;
     *  - main stream healthy again for [WIFI_RECOVER_MS], or no side link left -> back to the main stream;
     *  - nothing delivered anything for [Rc.HOST_READ_TIMEOUT_MS] -> end the session (same as the old Wi-Fi-only timeout).
     */
    private suspend fun sideSupervisor(
        conn: PeerConnection, cap: ScreenCapture, fp: String, session: BtSession, paths: RcHostPaths, tcpServer: ServerSocket?,
    ) {
        kotlinx.coroutines.coroutineScope {
            if (session.bt && bt.available()) launch(Dispatchers.IO) {
                val ch = bt.accept(session, BT_ACCEPT_MS) ?: return@launch
                ch.id = "bt"
                runLink(ch, conn, cap, fp, paths)
            }
            if (tcpServer != null) launch(Dispatchers.IO) {
                tcp.acceptLoop(tcpServer, session.key) { ch -> runLink(ch, conn, cap, fp, paths) }
            }
            var lastHb = 0L
            while (true) {
                delay(MONITOR_MS)
                val now = SystemClock.uptimeMillis()
                val wifiAge = now - paths.lastWifiRxAt
                val fresh = paths.fresh(now, SIDE_FRESH_MS)
                val best = fresh.firstOrNull()
                if (now - lastHb >= Rc.PATH_HB_MS) {
                    lastHb = now
                    // While a link carries video, video + acks prove it is alive; the others get a tiny heartbeat.
                    for (l in paths.links) if (l !== paths.active && !l.closed) runCatching { l.sendJson(jsonOf("t" to "hb")) }
                }
                val act = paths.active
                if (act == null) {
                    if (wifiAge > Rc.WIFI_STALL_MS && best != null) switchToSide(cap, best, paths)
                } else if (act !in fresh) {
                    // The link carrying the stream died: another live one if the main stream is still down, else back to the main stream.
                    if (wifiAge > Rc.WIFI_STALL_MS && best != null) switchToSide(cap, best, paths) else switchToWifi(cap, paths)
                } else if (wifiAge < Rc.WIFI_STALL_MS) {
                    if (paths.wifiGoodSince == 0L) paths.wifiGoodSince = now
                    if (now - paths.wifiGoodSince >= WIFI_RECOVER_MS) switchToWifi(cap, paths)
                } else {
                    paths.wifiGoodSince = 0L
                    // Still on the backup: if a better link came up (USB plugged in), move up to it.
                    if (best != null && best.priority < act.priority) switchToSide(cap, best, paths)
                }
                val cur = paths.active
                if (wifiAge > Rc.HOST_READ_TIMEOUT_MS && !(cur != null && cur in fresh)) {
                    conn.close()
                    return@coroutineScope
                }
            }
        }
    }

    /** One side link for its whole life: register it, read the controller's messages from it, unregister it. Blocking. */
    private fun runLink(ch: SecureChannel, conn: PeerConnection, cap: ScreenCapture, fp: String, paths: RcHostPaths) {
        // The controller re-dials a dead link before we noticed it died: the newest one wins.
        paths.links.filter { it.id == ch.id }.forEach { it.close(); paths.links.remove(it) }
        paths.links.add(ch)
        if (paths.closed) { // the session ended while this link was still in its handshake
            ch.close()
            paths.links.remove(ch)
            return
        }
        try {
            while (true) {
                val (kind, data) = ch.receive()
                if (kind != BtFrameCodec.KIND_JSON) continue
                if (!handleMessage(JSONObject(String(data, Charsets.UTF_8)), cap, fp, paths)) {
                    conn.close() // bye / permission revoked arriving over a side link ends the whole session
                    return
                }
            }
        } catch (e: Exception) {
            // link lost; the monitor notices
        } finally {
            ch.close()
            paths.links.remove(ch)
        }
    }

    /** Quality tier of the stream while it runs over [ch]: Bluetooth is slow, a TCP link carries what the viewer chose. */
    private fun tierFor(ch: SecureChannel): RcQuality = if (ch.lowBandwidth) RcQuality.BT else userQuality

    private fun switchToSide(cap: ScreenCapture, ch: SecureChannel, paths: RcHostPaths) {
        paths.epoch++
        paths.wifiGoodSince = 0L
        cap.pathReset()
        val note = packetOf(Rc.PKT_NOTE, "path:${ch.id}:${paths.epoch}")
        // The note must be the FIRST thing on the new link: it tells the viewer to start listening there.
        if (runCatching { ch.sendPacket(note, 0, note.size) }.isFailure) return
        paths.active = ch
        cap.setQuality(tierFor(ch))
        cap.requestKeyFrame()
    }

    private fun switchToWifi(cap: ScreenCapture, paths: RcHostPaths) {
        paths.epoch++
        paths.wifiGoodSince = 0L
        cap.pathReset()
        val text = "path:wifi:${paths.epoch}"
        val note = packetOf(Rc.PKT_NOTE, text)
        // Over every live side link too: the viewer may have lost the main stream first and be listening on any of them.
        for (l in paths.links) if (!l.closed) runCatching { l.sendPacket(note, 0, note.size) }
        notes.add(text)
        paths.active = null
        cap.setQuality(userQuality)
        cap.requestKeyFrame()
    }

    private fun sendPacket(conn: PeerConnection, type: Int, text: String) {
        val body = text.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(1 + body.size)
        pkt[0] = type.toByte()
        System.arraycopy(body, 0, pkt, 1, body.size)
        conn.sendFrame(pkt, 0, pkt.size)
        conn.flush()
    }

    private fun readLoop(conn: PeerConnection, cap: ScreenCapture, fp: String, paths: RcHostPaths? = null) {
        while (true) {
            val m = conn.receive()
            paths?.lastWifiRxAt = SystemClock.uptimeMillis()
            if (!handleMessage(m, cap, fp, paths)) return
        }
    }

    /** One controller message, from either path. Returns false when the session must end. */
    private fun handleMessage(m: JSONObject, cap: ScreenCapture, fp: String, paths: RcHostPaths?): Boolean {
        // Chủ máy tắt chia sẻ hoặc thu hồi quyền giữa chừng thì dừng ngay.
        if (!cap.alive || fp !in settings.remoteAllowed.value || !inputAvailable()) return false
        when (m.optString("t")) {
            "touch" -> {
                markActive(cap)
                routeTouch(m.optString("a"), m.optInt("p", 0), m.optDouble("x"), m.optDouble("y"), m.optLong("ts"))
            }
            "key" -> {
                markActive(cap)
                routeKey(m.optString("k"))
            }
            "text" -> {
                markActive(cap)
                RemoteAccessibilityService.instance?.edit(m.optString("s"), m.optInt("bs"))
            }
            "screen" -> {
                markActive(cap)
                handleScreen(m.optBoolean("off"))
            }
            "touchlock" -> handleTouchLock(m.optBoolean("on"))
            "hostmute" -> handleHostMute(m.optBoolean("on"))
            "quality" -> {
                val q = RcQuality.byId(m.optString("q"))
                if (q != RcQuality.BT) { // the Bluetooth tier is the host's own call, never a viewer's choice
                    userQuality = q
                    if (paths?.active?.lowBandwidth != true) cap.setQuality(q)
                }
            }
            "idr" -> {
                // Bên xem vừa gắn lại Surface (người dùng quay lại màn hình xem): đang tạm dừng vì không thao tác thì quay tiếp.
                if (cap.paused && !pausedForSleep) resumeCapture(cap)
                cap.requestKeyFrame()
            }
            "ack" -> if (paths == null || m.optInt("e", 0) == paths.epoch) cap.onAck(m.optLong("b"))
            "audio" -> cap.setAudioEnabled(m.optBoolean("on", true))
            "bye" -> return false
            else -> Unit // "ping", "hb" và tin lạ: bỏ qua
        }
        return true
    }

    /** Gửi các thông báo đang chờ; trả thời điểm gửi gần nhất, hoặc null nếu không có gì. */
    private suspend fun drainNotes(conn: PeerConnection, lock: Mutex): Long? {
        var sent: Long? = null
        while (true) {
            val n = notes.poll() ?: break
            lock.withLock { sendPacket(conn, Rc.PKT_NOTE, n) }
            sent = SystemClock.uptimeMillis()
        }
        return sent
    }

    /**
     * Bên điều khiển xin tắt/bật màn hình vật lý máy này. Chỉ chạy khi chủ máy đã bật công tắc riêng và Shizuku sẵn sàng;
     * còn lại báo `screen:denied`. Bật lại thì luôn được phép. Kết quả báo về qua [notes].
     */
    private fun handleScreen(off: Boolean) {
        if (!off && power?.isInteractive == false) wakeScreen() // máy ngủ kiểu thường: đánh thức (không mở khoá)
        if (off && priv.screenService() == null) {
            notes.add("screen:denied")
            return
        }
        if (off) sessionTurnedScreenOff = true
        priv.setScreenOff(off) { ok ->
            notes.add(if (ok) (if (off) "screen:off" else "screen:on") else "screen:error")
        }
    }

    /**
     * Bên điều khiển xin khoá/mở khoá cảm ứng vật lý máy này (chống loạn cảm ứng). Chỉ chạy khi chủ máy đã bật công tắc riêng
     * và Shizuku sẵn sàng; hết phiên là tự mở khoá. Kết quả về qua [notes]: `touch:locked`, `touch:unlocked`, `touch:denied`,
     * `touch:error:<mã>` (mã của PrivService, -1 = dịch vụ chưa sẵn sàng).
     */
    private fun handleTouchLock(on: Boolean) {
        if (on && !settings.privTouchLock.value) {
            notes.add("touch:denied")
            return
        }
        priv.setTouchLock(on) { ok, code ->
            notes.add(if (ok) (if (on) "touch:locked" else "touch:unlocked") else "touch:error:$code")
        }
    }

    /** Bên điều khiển xin tắt/trả loa máy này để chỉ bên xem nghe. */
    private fun handleHostMute(on: Boolean) {
        val ok = mute.set(on)
        notes.add(if (ok) (if (on) "mute:on" else "mute:off") else "mute:error")
    }

    // ---------------------------------------------------------------- bật/tắt màn hình ngoài phiên (từ thẻ thiết bị)

    /** Trạng thái màn hình máy này: 0 = đang sáng, 1 = đang tắt bình thường (ngủ/khoá), 2 = đang bị tắt từ xa (máy vẫn thức). */
    fun screenMode(): Int = when {
        priv.screenOff.value -> 2
        power?.isInteractive == false -> 1
        else -> 0
    }

    /** Thiết bị [fp] đang nằm trong danh sách được phép điều khiển máy này. */
    fun isAllowed(fp: String): Boolean = fp in settings.remoteAllowed.value

    /** Thiết bị [fp] có tắt được màn hình máy này không (được phép điều khiển + chủ máy đã bật công tắc + Shizuku sẵn sàng). */
    fun canTurnScreenOff(fp: String): Boolean =
        fp in settings.remoteAllowed.value && (ScreenLockAdmin.isActive(appCtx) || RemoteAccessibilityService.canLockScreen() || priv.screenService() != null)

    /**
     * Yêu cầu nhẹ "screen_set" từ thẻ thiết bị, không cần mở phiên điều khiển. Trả JSON trả lời:
     * `{"t":"screen_state","ok":true,"scr":0|1|2}` hoặc `{"t":"screen_state","ok":false,"reason":..}`.
     * Tắt: kiểu BÌNH THƯỜNG (khoá máy như bấm nút nguồn) qua dịch vụ trợ năng, không cần Shizuku; không có trợ năng thì mới dùng
     * kiểu "tắt hình, máy vẫn thức" của Shizuku (cần công tắc của chủ máy). Bật: được phép là đủ; nếu máy đang ngủ thì đánh thức
     * (không mở khoá), nếu đang bị tắt từ xa thì trả lại.
     */
    suspend fun setScreenFromPeer(fp: String, off: Boolean): JSONObject {
        fun deny(reason: String) = jsonOf("t" to "screen_state", "ok" to false, "reason" to reason)
        if (fp !in settings.remoteAllowed.value) return deny("not_allowed")
        if (!OwnerAlerts.canNotify(appCtx)) return deny("notifications_off")
        if (off) {
            val a11y = RemoteAccessibilityService.instance
            if (ScreenLockAdmin.isActive(appCtx)) {
                if (priv.screenOff.value) priv.restoreScreen()
                if (!ScreenLockAdmin.lock(appCtx)) return deny("error")
                return jsonOf("t" to "screen_state", "ok" to true, "scr" to 1)
            }
            if (a11y != null && RemoteAccessibilityService.canLockScreen()) {
                if (priv.screenOff.value) priv.restoreScreen() // đang tắt kiểu Shizuku thì trả lại trước, tránh chồng hai kiểu
                if (!a11y.lockScreen()) return deny("error")
                return jsonOf("t" to "screen_state", "ok" to true, "scr" to 1)
            }
            if (!settings.privScreenOff.value) return deny("no_accessibility")
            if (priv.screenService() == null) return deny("no_shizuku")
            val ok = suspendCancellableCoroutine<Boolean> { c ->
                priv.setScreenOff(true) { r -> if (c.isActive) c.resume(r) }
            }
            if (!ok) return deny("error")
        } else if (priv.screenOff.value) {
            val ok = suspendCancellableCoroutine<Boolean> { c ->
                priv.setScreenOff(false) { r -> if (c.isActive) c.resume(r) }
            }
            if (!ok) return deny("error")
        } else if (power?.isInteractive == false) {
            wakeScreen()
        }
        return jsonOf("t" to "screen_state", "ok" to true, "scr" to (if (off) 2 else 0))
    }

    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        runCatching {
            power?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "wds:wake-screen",
            )?.acquire(5_000L)
        }
    }

    // ---------------------------------------------------------------- quay tự động + tạm dừng thông minh

    /**
     * Bật quay màn hình bằng Shizuku (gương màn hình do PrivService tạo, KHÔNG hộp thoại hệ thống) cho phiên điều khiển vừa tới.
     * Vẫn báo cho chủ máy: thông báo thường trực + báo nổi + rung, nhãn đỏ của dịch vụ trợ năng (qua [sharing]).
     * @return null nếu không dựng được (Shizuku chết, máy không cho tạo màn hình ảo...).
     */
    private suspend fun startAutoCapture(controller: String): ScreenCapture? {
        val cap = ScreenCapture(appCtx, ShizukuMirrorSource(priv), true) { /* nguồn mất: luồng ghi thấy hàng đợi đóng và kết thúc phiên */ }
        capture = cap
        autoOwned = true
        acquireAutoLocks()
        sharing.value = true
        cap.start()
        val ok = withTimeoutOrNull(AUTO_START_TIMEOUT_MS) {
            while (!cap.ready && cap.alive) delay(40)
            cap.alive
        } ?: false
        if (!ok) {
            stopAutoCapture()
            return null
        }
        ScreenCaptureService.notifyAutoViewer(appCtx, controller, System.currentTimeMillis())
        return cap
    }

    private fun stopAutoCapture() {
        if (!autoOwned) return
        autoOwned = false
        capture?.let { runCatching { it.stop() } }
        capture = null
        sharing.value = false
        capturePaused.value = false
        releaseAutoLocks()
        ScreenCaptureService.cancelNotifications(appCtx)
    }

    /** Nút Dừng (thông báo / màn hình chủ máy): ngắt thiết bị đang điều khiển, phiên kết thúc và quay tự động tắt theo. */
    fun endAutoSession() {
        if (autoOwned) currentConn?.close()
    }

    @Suppress("DEPRECATION")
    private fun acquireAutoLocks() {
        if (autoCpu == null) {
            autoCpu = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wds:remote-auto-cpu")?.apply { setReferenceCounted(false) }
        }
        autoCpu?.acquire(AUTO_LOCK_MS)
        if (autoWifi == null) {
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            autoWifi = appCtx.getSystemService(WifiManager::class.java)
                ?.createWifiLock(mode, "wds:remote-auto")?.apply { setReferenceCounted(false) }
        }
        if (autoWifi?.isHeld == false) autoWifi?.acquire()
    }

    private fun releaseAutoLocks() {
        autoCpu?.let { if (it.isHeld) runCatching { it.release() } }
        autoWifi?.let { if (it.isHeld) runCatching { it.release() } }
    }

    /** Bên điều khiển vừa thao tác: ghi nhận, và nếu đang tạm dừng vì không thao tác thì quay tiếp. */
    private fun markActive(cap: ScreenCapture) {
        lastInputAt = SystemClock.uptimeMillis()
        if (cap.paused && !pausedForSleep) resumeCapture(cap)
    }

    private fun pauseCapture(cap: ScreenCapture, forSleep: Boolean) {
        pausedForSleep = forSleep
        cap.pause()
        capturePaused.value = true
        if (autoOwned) releaseAutoLocks()
        notes.add("cap:paused")
    }

    private fun resumeCapture(cap: ScreenCapture) {
        if (!cap.paused || !resuming.compareAndSet(false, true)) return
        pausedForSleep = false
        activeAt = SystemClock.uptimeMillis()
        if (autoOwned) acquireAutoLocks()
        cap.resume { ok ->
            resuming.set(false)
            if (ok) {
                capturePaused.value = false
                notes.add("cap:resumed")
            }
        }
    }

    /** Mỗi giây: hỏi [CapturePolicy] xem nên tạm dừng/quay tiếp không; đang quay thì gia hạn khoá CPU có thời hạn (tự hết hạn nếu app chết). */
    private suspend fun governor(cap: ScreenCapture) {
        activeAt = SystemClock.uptimeMillis()
        while (true) {
            delay(1_000)
            val now = SystemClock.uptimeMillis()
            val remoteOff = priv.screenOff.value
            val asleep = power?.isInteractive == false && !remoteOff
            val since = now - maxOf(activeAt, lastInputAt)
            when (CapturePolicy.decide(cap.paused, pausedForSleep, settings.captureIdleSec.value, since, asleep, remoteOff)) {
                Action.PAUSE_IDLE -> pauseCapture(cap, false)
                Action.PAUSE_SLEEP -> pauseCapture(cap, true)
                Action.RESUME_WAKE -> resumeCapture(cap)
                Action.NONE -> if (autoOwned && !cap.paused) autoCpu?.acquire(AUTO_LOCK_MS)
            }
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

        /** How long the controlled device waits for the viewer to connect over Bluetooth. */
        const val BT_ACCEPT_MS = 20_000L
        const val MONITOR_MS = 250L

        /** A side link counts as alive if any frame (heartbeat, ack, input) arrived this recently. */
        const val SIDE_FRESH_MS = 2_500L

        /** Wi-Fi must stay healthy this long before the stream leaves Bluetooth again (avoids flapping). */
        const val WIFI_RECOVER_MS = 4_000L

        /** Chờ bộ mã hoá + gương dựng xong khi tự bật quay. */
        const val AUTO_START_TIMEOUT_MS = 4_000L

        /** Khoá CPU của quay tự động có thời hạn, được [governor] gia hạn mỗi giây khi đang quay. */
        const val AUTO_LOCK_MS = 2 * 60 * 1000L
    }
}
