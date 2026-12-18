package com.wds.storage.remote

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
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

    suspend fun serve(conn: PeerConnection, controllerFp: String, controllerName: String, mode: String = "video") {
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
            conn.send(jsonOf("t" to "rc_ok", "w" to w, "h" to h))
            conn.setTimeout(Rc.HOST_READ_TIMEOUT_MS)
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
                    val writer = launch(Dispatchers.IO) { writeLoop(conn, cap, sendLock) }
                    val audioWriter = launch(Dispatchers.IO) { audioLoop(conn, cap, sendLock) }
                    val gov = launch(Dispatchers.Default) { governor(cap) }
                    try {
                        readLoop(conn, cap, controllerFp)
                    } finally {
                        writer.cancel()
                        audioWriter.cancel()
                        gov.cancel()
                        conn.close() // mở khóa luồng ghi đang chặn trên socket
                    }
                }
            } finally {
                cap.removeViewer()
            }
        } catch (e: IOException) {
            // Bên điều khiển đóng kết nối, rớt mạng hoặc quá hạn: phiên kết thúc bình thường.
        } finally {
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
    private suspend fun audioLoop(conn: PeerConnection, cap: ScreenCapture, lock: Mutex) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        try {
            while (true) {
                val u = cap.audioOut.receiveCatching().getOrNull() ?: return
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
                "quality" -> cap.setQuality(RcQuality.byId(m.optString("q")))
                "idr" -> {
                    // Bên xem vừa gắn lại Surface (người dùng quay lại màn hình xem): đang tạm dừng vì không thao tác thì quay tiếp.
                    if (cap.paused && !pausedForSleep) resumeCapture(cap)
                    cap.requestKeyFrame()
                }
                "ack" -> cap.onAck(m.optLong("b"))
                "audio" -> cap.setAudioEnabled(m.optBoolean("on", true))
                "bye" -> return
                else -> Unit // "ping" và tin lạ: bỏ qua
            }
        }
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
        val cap = ScreenCapture(appCtx, ShizukuMirrorSource(priv), false) { /* nguồn mất: luồng ghi thấy hàng đợi đóng và kết thúc phiên */ }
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

        /** Chờ bộ mã hoá + gương dựng xong khi tự bật quay. */
        const val AUTO_START_TIMEOUT_MS = 4_000L

        /** Khoá CPU của quay tự động có thời hạn, được [governor] gia hạn mỗi giây khi đang quay. */
        const val AUTO_LOCK_MS = 2 * 60 * 1000L
    }
}
