package com.wds.storage.priv

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import java.util.concurrent.Executors
import com.wds.storage.device.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/** Tình trạng của lớp đặc quyền (Shizuku). Chỉ [READY] mới chèn được cảm ứng. */
enum class PrivState {
    NOT_INSTALLED, // chưa cài app Shizuku
    NOT_RUNNING,   // đã cài nhưng chưa khởi động (cần bật lại sau mỗi lần khởi động máy nếu không root)
    NEED_PERMISSION, // Shizuku chạy, app này chưa được cấp quyền
    IDLE,          // đã cấp quyền nhưng chủ máy chưa bật công tắc đồng thuận trong app
    CONNECTING,
    READY,
    UNSUPPORTED,   // Shizuku quá cũ, hoặc máy không cho chèn sự kiện (xem [error])
}

/**
 * Cổng duy nhất để dùng Shizuku. Lớp đặc quyền là TUỲ CHỌN và cần chủ máy đồng ý trong app:
 *  - Không bao giờ bind dịch vụ đặc quyền khi cả bốn công tắc [SettingsStore.privTouch], [SettingsStore.privScreenOff],
 *    [SettingsStore.privTouchLock] và [SettingsStore.privAutoCapture] đang tắt.
 *  - [input] / [screenService] trả null ngay khi công tắc tương ứng tắt (kiểm tra từng sự kiện), nên tắt là ngắt tức thì.
 *  - Mọi lỗi đều quay về đường trợ năng sẵn có; không bao giờ chặn luồng chính hay làm sập app.
 */
class ShizukuGate(private val app: Context, private val settings: SettingsStore) {
    val state = MutableStateFlow(PrivState.NOT_RUNNING)
    private val _error = MutableStateFlow<String?>(null)

    /** Lý do chi tiết khi [state] = UNSUPPORTED (hoặc null). */
    val error: StateFlow<String?> = _error

    /** true khi máy này đang bị tắt màn hình từ xa (cho UI và để Host biết cần trả lại). */
    val screenOff = MutableStateFlow(false)

    /** true khi cảm ứng vật lý của máy này đang bị khoá từ xa (cho UI và để Host biết cần mở khoá). */
    val touchLocked = MutableStateFlow(false)

    @Volatile private var svc: IPrivService? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "priv-screen").apply { isDaemon = true } }
    private var wake: PowerManager.WakeLock? = null
    private val lease = object : Runnable {
        override fun run() {
            if (!screenOff.value) return
            svc?.let { s -> runCatching { s.screenLease() } } // oneway: không chặn
            main.postDelayed(this, LEASE_BEAT_MS)
        }
    }
    private val touchBeat = object : Runnable {
        override fun run() {
            if (!touchLocked.value) return
            svc?.let { s -> runCatching { s.touchLockLease() } } // oneway: không chặn
            main.postDelayed(this, LEASE_BEAT_MS)
        }
    }
    private var bound = false
    private var started = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, PrivService::class.java.name))
            .processNameSuffix("priv")
            .daemon(false) // app chết thì dịch vụ chết theo, không để tiến trình shell mồ côi
            .debuggable(false)
            .version(SERVICE_VERSION)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!binder.pingBinder()) return
            val s = IPrivService.Stub.asInterface(binder)
            val code = runCatching { s.probe() }.getOrDefault(-1)
            if (code == 0) {
                svc = s
                _error.value = null
                state.value = PrivState.READY
            } else {
                svc = null
                _error.value = when (code) {
                    1 -> Loc.t(R.string.this_device_doesn_t_allow_the)
                    2 -> Loc.t(R.string.this_device_has_no_touch_event)
                    3 -> Loc.t(R.string.couldn_t_read_the_screen_size)
                    else -> Loc.t(R.string.the_privileged_service_returned_error, code)
                }
                state.value = PrivState.UNSUPPORTED
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            svc = null
            bound = false
            resetScreenState()
            resetTouchLockState()
            refresh()
        }
    }

    private val onBinder = Shizuku.OnBinderReceivedListener { refresh() }
    private val onDead = Shizuku.OnBinderDeadListener {
        svc = null
        bound = false
        resetScreenState()
        resetTouchLockState()
        refresh()
    }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    /** Gọi một lần lúc app khởi động. */
    fun start() {
        if (started) return
        started = true
        // Lối thoát cho người đang cầm máy: bấm nút nguồn là mở khoá cảm ứng.
        app.registerReceiver(
            object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (touchLocked.value) setTouchLock(false) { _, _ -> }
                }
            },
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF),
        )
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
        scope.launch { settings.privTouch.collect { refresh() } }
        scope.launch {
            settings.privScreenOff.collect { on ->
                if (!on) restoreScreen() // chủ máy vừa tắt đồng thuận: trả màn hình ngay
                refresh()
            }
        }
        scope.launch { settings.privAutoCapture.collect { refresh() } }
        scope.launch {
            settings.privTouchLock.collect { on ->
                if (!on) restoreTouch() // chủ máy vừa tắt đồng thuận: mở khoá ngay
                refresh()
            }
        }
    }

    /** Đọc lại trạng thái Shizuku và bind/unbind cho khớp công tắc đồng thuận. Gọi trên luồng chính. */
    fun refresh() {
        try {
            if (!Shizuku.pingBinder()) {
                unbind()
                state.value = if (isShizukuInstalled()) PrivState.NOT_RUNNING else PrivState.NOT_INSTALLED
                return
            }
            if (Shizuku.isPreV11()) {
                unbind()
                _error.value = Loc.t(R.string.shizuku_is_too_old_please_update)
                state.value = PrivState.UNSUPPORTED
                return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                unbind()
                state.value = PrivState.NEED_PERMISSION
                return
            }
            if (!settings.privTouch.value && !settings.privScreenOff.value && !settings.privTouchLock.value && !settings.privAutoCapture.value) {
                unbind()
                state.value = PrivState.IDLE
                return
            }
            if (!bound) {
                bound = true
                state.value = PrivState.CONNECTING
                Shizuku.bindUserService(args, conn)
            }
        } catch (e: Throwable) {
            bound = false
            svc = null
            _error.value = "${e.javaClass.simpleName}: ${e.message}"
            state.value = PrivState.UNSUPPORTED
        }
    }

    private fun unbind() {
        val s = svc
        svc = null
        if (s != null) runCatching { s.cancelAll() }
        // Gỡ dịch vụ (remove = true) làm PrivService.destroy() chạy, tự bật lại màn hình và nhả khoá cảm ứng; ở đây chỉ dọn phía app.
        resetScreenState()
        resetTouchLockState()
        if (bound) {
            bound = false
            runCatching { Shizuku.unbindUserService(args, conn, true) }
        }
    }

    /**
     * Dịch vụ chèn cảm ứng nếu ĐỦ ba điều kiện: chủ máy đã bật công tắc, Shizuku đang chạy và đã cấp quyền, dịch vụ còn sống.
     * Gọi từ luồng bất kỳ (Host đọc mỗi sự kiện).
     */
    fun input(): IPrivService? {
        if (!settings.privTouch.value) return null
        val s = svc ?: return null
        return if (s.asBinder().isBinderAlive) s else null
    }

    /** Dịch vụ tắt màn hình nếu chủ máy đã bật công tắc riêng, Shizuku sẵn sàng và dịch vụ còn sống. */
    fun screenService(): IPrivService? {
        if (!settings.privScreenOff.value) return null
        val s = svc ?: return null
        return if (s.asBinder().isBinderAlive) s else null
    }

    /** Dịch vụ gương màn hình (quay không hộp thoại) nếu chủ máy đã bật công tắc riêng, Shizuku sẵn sàng và dịch vụ còn sống. */
    fun mirrorService(): IPrivService? {
        if (!settings.privAutoCapture.value) return null
        val s = svc ?: return null
        return if (s.asBinder().isBinderAlive) s else null
    }

    /** Dịch vụ còn sống bất kể công tắc: chỉ để DỪNG gương (dừng luôn được phép). */
    fun mirrorServiceForStop(): IPrivService? {
        val s = svc ?: return null
        return if (s.asBinder().isBinderAlive) s else null
    }

    /** Dịch vụ khoá cảm ứng nếu chủ máy đã bật công tắc riêng, Shizuku sẵn sàng và dịch vụ còn sống. */
    fun touchLockService(): IPrivService? {
        if (!settings.privTouchLock.value) return null
        val s = svc ?: return null
        return if (s.asBinder().isBinderAlive) s else null
    }

    /**
     * Khoá/mở khoá cảm ứng vật lý của máy này. [done] chạy trên luồng chính: (thành công, mã lỗi của PrivService; 0 = ổn).
     * Mở khoá luôn được phép (kể cả khi công tắc vừa tắt); khoá thì cần công tắc [SettingsStore.privTouchLock].
     */
    fun setTouchLock(lock: Boolean, done: (Boolean, Int) -> Unit) {
        val s = (if (lock) touchLockService() else svc)
        if (s == null) {
            main.post { done(false, -1) }
            return
        }
        worker.execute {
            val code = runCatching { s.setTouchLock(lock) }.getOrDefault(-1)
            main.post {
                if (code == 0) applyTouchState(lock)
                done(code == 0, code)
            }
        }
    }

    /** Hết phiên điều khiển hoặc tắt đồng thuận: nếu đang khoá cảm ứng thì mở lại. */
    fun restoreTouch() {
        if (touchLocked.value) setTouchLock(false) { _, _ -> }
    }

    private fun applyTouchState(locked: Boolean) {
        touchLocked.value = locked
        main.removeCallbacks(touchBeat)
        if (locked) {
            buzz()
            main.postDelayed(touchBeat, LEASE_BEAT_MS)
        }
    }

    private fun resetTouchLockState() {
        touchLocked.value = false
        main.removeCallbacks(touchBeat)
    }

    /**
     * Tắt/bật màn hình vật lý của máy này (máy vẫn thức). [done] chạy trên luồng chính với true nếu thành công.
     * Bật lại luôn được phép (kể cả khi công tắc vừa tắt); tắt thì cần công tắc [SettingsStore.privScreenOff].
     */
    fun setScreenOff(off: Boolean, done: (Boolean) -> Unit) {
        val s = (if (off) screenService() else svc)
        if (s == null) {
            main.post { done(false) }
            return
        }
        worker.execute {
            val ok = runCatching { s.setScreenOff(off) }.getOrDefault(-1) == 0
            main.post {
                if (ok) applyScreenState(off)
                done(ok)
            }
        }
    }

    /** Hết phiên điều khiển hoặc tắt đồng thuận: nếu đang tắt màn hình thì bật lại. */
    fun restoreScreen() {
        if (screenOff.value) setScreenOff(false) { }
    }

    private fun applyScreenState(off: Boolean) {
        screenOff.value = off
        main.removeCallbacks(lease)
        if (off) {
            acquireWake()
            buzz()
            main.postDelayed(lease, LEASE_BEAT_MS)
        } else {
            releaseWake()
        }
    }

    private fun resetScreenState() {
        screenOff.value = false
        main.removeCallbacks(lease)
        releaseWake()
    }

    /** Giữ máy "thức" khi màn hình vật lý tắt, kẻo hết thời gian chờ màn hình thì máy ngủ và dừng ghi hình. */
    @Suppress("DEPRECATION")
    private fun acquireWake() {
        if (wake?.isHeld == true) return
        wake = runCatching {
            app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "wds:screen-off")
                .apply {
                    setReferenceCounted(false)
                    acquire(8 * 60 * 60 * 1000L)
                }
        }.getOrNull()
    }

    private fun releaseWake() {
        wake?.let { if (it.isHeld) runCatching { it.release() } }
        wake = null
    }

    /** Rung ngắn để chủ máy biết màn hình vừa bị tắt từ xa. */
    private fun buzz() {
        runCatching {
            app.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    /** Nhả mọi ngón đang chạm bằng đường đặc quyền, kể cả khi công tắc vừa bị tắt giữa phiên. */
    fun cancelInput() {
        svc?.let { runCatching { it.cancelAll() } }
    }

    /** Xin quyền Shizuku cho app này; nếu đã bị "từ chối vĩnh viễn" thì mở app Shizuku để chủ máy cấp tay. */
    fun requestPermission() {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()) {
                Shizuku.requestPermission(REQ_CODE)
                return
            }
        } catch (_: Throwable) {
        }
        openShizuku()
    }

    fun openShizuku() {
        val intent = app.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
            ?: Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/"))
        runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun isShizukuInstalled(): Boolean = try {
        app.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private companion object {
        const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
        const val REQ_CODE = 4242
        const val SERVICE_VERSION = 6 // tăng khi đổi IPrivService để Shizuku dựng lại tiến trình
        const val LEASE_BEAT_MS = 5_000L
    }
}
