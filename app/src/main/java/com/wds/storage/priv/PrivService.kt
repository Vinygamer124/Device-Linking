package com.wds.storage.priv

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.Rect
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.lang.reflect.Field
import java.lang.reflect.Method
import kotlin.system.exitProcess

/**
 * Chạy trong tiến trình riêng với quyền shell (uid 2000) do Shizuku dựng lên (UserService), KHÔNG chạy trong app.
 * Việc duy nhất của bước 1: chèn cảm ứng đa ngón thật (MotionEvent) và vài phím điều hướng qua InputManager ẩn,
 * cùng đường với `adb shell input` / scrcpy. Không có hàng đợi gesture, không giới hạn thời lượng nét như
 * AccessibilityService.dispatchGesture, nên chạm nhanh, vuốt liên tục và joystick trong game mượt hơn.
 *
 * Tiến trình do app_process khởi động nên không bị chặn hidden API như app thường (cùng cách scrcpy làm).
 * Mọi tham chiếu hidden API đều qua reflection và được kiểm tra một lần ở [probe].
 */
class PrivService : IPrivService.Stub() {
    private class Ptr(val id: Int, var x: Float, var y: Float)

    private val lock = Any()
    private val ptrs = ArrayList<Ptr>(MAX)
    private val props = Array(MAX) { MotionEvent.PointerProperties() }
    private val coords = Array(MAX) { MotionEvent.PointerCoords() }
    private var downTime = 0L

    private var inputMgr: Any? = null
    private var inject: Method? = null
    private var dispMgr: Any? = null
    private var getDisplayInfo: Method? = null
    private var fieldW: Field? = null
    private var fieldH: Field? = null
    private var fieldLayer: Field? = null
    @Volatile private var layerStack = 0
    private var screenW = 1
    private var screenH = 1
    private val initError: Int

    // Tắt màn hình (bước 2)
    private val powerLock = Any()
    private var displayTokens: List<IBinder>? = null
    private var setPowerMode: Method? = null
    @Volatile private var screenOffNow = false
    @Volatile private var leaseUntil = 0L
    private var watchdog: Thread? = null

    // Khoá cảm ứng vật lý (bước 3): giữ độc quyền các thiết bị cảm ứng trong /dev/input bằng EVIOCGRAB.
    private val touchLockObj = Any()
    private val grabbed = ArrayList<java.io.FileInputStream>()
    private var ioctlOs: Any? = null
    private var ioctlMethod: Method? = null
    private var ioctlRefCtor: java.lang.reflect.Constructor<*>? = null
    @Volatile private var touchLockedNow = false
    @Volatile private var touchLeaseUntil = 0L
    private var touchWatchdog: Thread? = null

    // Gương màn hình không cần MediaProjection (bước 4): màn hình ảo do tiến trình shell tạo, đổ vào Surface của bộ mã hoá bên app.
    private val mirrorLock = Any()
    private var mirrorVd: VirtualDisplay? = null   // đường DisplayManager
    private var mirrorToken: IBinder? = null       // đường SurfaceControl (Android <= 13)
    @Volatile private var mirrorUp = false
    @Volatile private var mirrorLeaseUntil = 0L
    private var mirrorWatchdog: Thread? = null

    // Thu tiếng không cần MediaProjection (bước 5): AudioRecord REMOTE_SUBMIX trong tiến trình shell, PCM chảy qua đường ống về app.
    private val audioLock = Any()
    private var audioRec: android.media.AudioRecord? = null
    private var audioOut: java.io.OutputStream? = null
    private var audioThread: Thread? = null
    @Volatile private var audioRun = false
    @Volatile private var audioLeaseUntil = 0L

    init {
        initError = resolve()
    }

    private fun resolve(): Int {
        // InputManagerGlobal (Android 14+) rồi tới InputManager (cũ hơn); cần đủ getInstance + injectInputEvent.
        var found = false
        var gotInstance = false
        for (name in arrayOf("android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager")) {
            try {
                val cls = Class.forName(name)
                val getInstance = cls.getDeclaredMethod("getInstance").apply { isAccessible = true }
                val inst = getInstance.invoke(null) ?: continue
                gotInstance = true
                val m = try {
                    cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
                } catch (_: NoSuchMethodException) {
                    cls.getDeclaredMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
                }
                m.isAccessible = true
                inputMgr = inst
                inject = m
                found = true
                break
            } catch (_: Throwable) {
                // Thử lớp kế tiếp.
            }
        }
        if (!found) return if (gotInstance) 2 else 1
        try {
            val dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal")
            dispMgr = dmgCls.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
            getDisplayInfo = dmgCls.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
            val infoCls = Class.forName("android.view.DisplayInfo")
            fieldW = infoCls.getDeclaredField("logicalWidth").apply { isAccessible = true }
            fieldH = infoCls.getDeclaredField("logicalHeight").apply { isAccessible = true }
            fieldLayer = runCatching { infoCls.getDeclaredField("layerStack").apply { isAccessible = true } }.getOrNull()
            if (!refreshSize()) return 3
        } catch (_: Throwable) {
            return 3
        }
        return 0
    }

    /** Kích thước màn hình theo hướng hiện tại (đã tính xoay), pixel. */
    private fun refreshSize(): Boolean {
        return try {
            val info = getDisplayInfo?.invoke(dispMgr, 0) ?: return false
            val w = fieldW?.getInt(info) ?: return false
            val h = fieldH?.getInt(info) ?: return false
            if (w <= 0 || h <= 0) return false
            screenW = w
            screenH = h
            fieldLayer?.let { f -> runCatching { layerStack = f.getInt(info) } }
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun destroy() {
        cancelAll()
        if (screenOffNow) applyPower(false) // Shizuku gọi destroy khi app gỡ dịch vụ: luôn trả màn hình về như cũ
        applyTouchLock(false) // và luôn nhả khoá cảm ứng
        releaseMirror() // và dừng gương màn hình
        stopAudio() // và dừng thu tiếng
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun getSdk(): Int = Build.VERSION.SDK_INT

    override fun probe(): Int = initError

    override fun setScreenOff(off: Boolean): Int = applyPower(off)

    override fun screenLease() {
        if (screenOffNow) leaseUntil = SystemClock.uptimeMillis() + LEASE_MS
    }

    override fun setTouchLock(on: Boolean): Int = applyTouchLock(on)

    override fun startMirror(surface: Surface?, outW: Int, outH: Int, dpi: Int): Int {
        if (surface == null || !surface.isValid || outW <= 0 || outH <= 0) return 11
        synchronized(mirrorLock) {
            if (mirrorUp) return updateMirror(surface, outW, outH, dpi)
            refreshSize()
            val dm = if (Build.VERSION.SDK_INT >= 34) arrayOf(::mirrorViaDisplayManager, ::mirrorViaSurfaceControl)
            else arrayOf(::mirrorViaSurfaceControl, ::mirrorViaDisplayManager)
            for (f in dm) {
                if (f(surface, outW, outH, dpi)) {
                    mirrorUp = true
                    mirrorLeaseUntil = SystemClock.uptimeMillis() + MIRROR_LEASE_MS
                    startMirrorWatchdog()
                    return 0
                }
            }
            return 10
        }
    }

    override fun updateMirror(surface: Surface?, outW: Int, outH: Int, dpi: Int): Int {
        synchronized(mirrorLock) {
            if (!mirrorUp) return 12
            mirrorLeaseUntil = SystemClock.uptimeMillis() + MIRROR_LEASE_MS
            refreshSize() // máy có thể vừa xoay
            return try {
                val vd = mirrorVd
                if (vd != null) {
                    if (outW > 0 && outH > 0) vd.resize(outW, outH, if (dpi > 0) dpi else DEFAULT_DPI)
                    vd.surface = surface
                } else {
                    val t = mirrorToken ?: return 12
                    applySurfaceControl(t, surface, if (outW > 0) outW else mirrorOutW, if (outH > 0) outH else mirrorOutH)
                }
                0
            } catch (_: Throwable) {
                10
            }
        }
    }

    override fun stopMirror() = releaseMirror()

    override fun mirrorLease() {
        val now = SystemClock.uptimeMillis()
        if (mirrorUp) mirrorLeaseUntil = now + MIRROR_LEASE_MS
        if (audioRun) audioLeaseUntil = now + MIRROR_LEASE_MS
    }

    override fun startAudio(sink: ParcelFileDescriptor?): Int {
        if (sink == null) return 15
        synchronized(audioLock) {
            stopAudioLocked()
            // Ưu tiên bắt luồng phát của ứng dụng: không phụ thuộc âm lượng máy. REMOTE_SUBMIX chỉ là đường lùi,
            // vì âm lượng máy bằng 0 thì bên xem cũng mất tiếng.
            val rec = createPolicyRecord() ?: createSubmixRecord()
            if (rec == null) {
                runCatching { sink.close() }
                return 13
            }
            if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) {
                runCatching { rec.release() }
                unregisterAudioPolicy()
                runCatching { sink.close() }
                return 14
            }
            val out = ParcelFileDescriptor.AutoCloseOutputStream(sink)
            audioRec = rec
            audioOut = out
            audioRun = true
            audioLeaseUntil = SystemClock.uptimeMillis() + MIRROR_LEASE_MS
            audioThread = Thread({
                val buf = ByteArray(AUDIO_CHUNK)
                try {
                    rec.startRecording()
                    while (audioRun) {
                        if (SystemClock.uptimeMillis() > audioLeaseUntil) break
                        val n = rec.read(buf, 0, buf.size)
                        if (n > 0) out.write(buf, 0, n) else if (n < 0) break else Thread.sleep(5)
                    }
                } catch (_: Throwable) {
                    // app đóng đường ống hoặc AudioRecord lỗi: dừng
                } finally {
                    synchronized(audioLock) { if (audioRec === rec) stopAudioLocked() }
                }
            }, "wds-submix").apply { isDaemon = true; start() }
            return 0
        }
    }

    override fun stopAudio() {
        synchronized(audioLock) { stopAudioLocked() }
    }

    private fun stopAudioLocked() {
        audioRun = false
        audioRec?.let { r ->
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        audioRec = null
        unregisterAudioPolicy()
        runCatching { audioOut?.close() }
        audioOut = null
        audioThread = null
    }

    private var audioPolicy: Any? = null

    /**
     * Android 13+: bắt âm thanh bằng AudioPolicy (cách của scrcpy `--audio-source=playback --audio-dup`, Apache-2.0).
     * Lấy từ luồng phát TRƯỚC âm lượng máy nên tắt loa máy này bên xem vẫn nghe; LOOP_BACK_RENDER để loa vẫn phát bình thường.
     * Toàn API ẩn nên gọi bằng reflection; lỗi (kể cả máy cũ hơn) thì trả null để dùng REMOTE_SUBMIX.
     */
    @android.annotation.SuppressLint("PrivateApi")
    private fun createPolicyRecord(): android.media.AudioRecord? {
        if (Build.VERSION.SDK_INT < 33) return null
        return try {
            val int = Int::class.javaPrimitiveType
            val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
            val ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val ruleBuilder = ruleBuilderCls.getConstructor().newInstance()
            ruleBuilderCls.getMethod("setTargetMixRole", int)
                .invoke(ruleBuilder, ruleCls.getField("MIX_ROLE_PLAYERS").getInt(null))
            val matchUsage = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
            val addRule = ruleBuilderCls.getMethod("addMixRule", int, Any::class.java)
            for (usage in intArrayOf(
                android.media.AudioAttributes.USAGE_MEDIA,
                android.media.AudioAttributes.USAGE_GAME,
                android.media.AudioAttributes.USAGE_UNKNOWN,
                android.media.AudioAttributes.USAGE_ALARM,
                android.media.AudioAttributes.USAGE_NOTIFICATION,
                android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
                android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT,
                android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
                android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
                android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
                android.media.AudioAttributes.USAGE_ASSISTANT,
            )) {
                val attrs = android.media.AudioAttributes.Builder().setUsage(usage).build()
                addRule.invoke(ruleBuilder, matchUsage, attrs)
            }
            val rule = ruleBuilderCls.getMethod("build").invoke(ruleBuilder)

            val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
            val mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mixBuilder = mixBuilderCls.getConstructor(ruleCls).newInstance(rule)
            val fmt = android.media.AudioFormat.Builder()
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_RATE)
                .setChannelMask(android.media.AudioFormat.CHANNEL_IN_STEREO)
                .build()
            mixBuilderCls.getMethod("setFormat", android.media.AudioFormat::class.java).invoke(mixBuilder, fmt)
            mixBuilderCls.getMethod("setRouteFlags", int).invoke(mixBuilder, ROUTE_FLAG_LOOP_BACK_RENDER)
            val mix = mixBuilderCls.getMethod("build").invoke(mixBuilder)

            val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
            val policyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val policyBuilder = policyBuilderCls.getConstructor(Context::class.java).newInstance(ShellContext())
            policyBuilderCls.getMethod("addMix", mixCls).invoke(policyBuilder, mix)
            val policy = policyBuilderCls.getMethod("build").invoke(policyBuilder)

            val register = android.media.AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", policyCls)
                .apply { isAccessible = true }
            if (register.invoke(null, policy) != 0) return null
            audioPolicy = policy
            policyCls.getMethod("createAudioRecordSink", mixCls).invoke(policy, mix) as android.media.AudioRecord
        } catch (t: Throwable) {
            android.util.Log.w("PrivService", "audio policy capture unavailable", t)
            unregisterAudioPolicy() // đăng ký rồi mà tạo AudioRecord lỗi thì phải gỡ, kẻo loa bị ảnh hưởng
            null
        }
    }

    private fun unregisterAudioPolicy() {
        val policy = audioPolicy ?: return
        audioPolicy = null
        runCatching {
            android.media.AudioManager::class.java
                .getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policy.javaClass)
                .apply { isAccessible = true }
                .invoke(null, policy)
        }
    }

    /**
     * AudioRecord nguồn REMOTE_SUBMIX (8, ẩn) = toàn bộ âm thanh máy đang phát, như scrcpy. Android 12+ bắt buộc có ngữ cảnh
     * mang danh shell nên gọi Builder.setContext (ẩn) bằng reflection; thấp hơn thì thử đường cũ, không được thì trả null.
     */
    private fun createSubmixRecord(): android.media.AudioRecord? = try {
        val fmt = android.media.AudioFormat.Builder()
            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(AUDIO_RATE)
            .setChannelMask(android.media.AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val b = android.media.AudioRecord.Builder()
        if (Build.VERSION.SDK_INT >= 31) {
            android.media.AudioRecord.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, ShellContext())
        }
        b.setAudioSource(REMOTE_SUBMIX)
        b.setAudioFormat(fmt)
        b.setBufferSizeInBytes(AUDIO_CHUNK * 16)
        b.build()
    } catch (_: Throwable) {
        null
    }

    private var mirrorOutW = 0
    private var mirrorOutH = 0

    /** Android 11+: DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror, surface) ẩn, như scrcpy. */
    private fun mirrorViaDisplayManager(surface: Surface, w: Int, h: Int, dpi: Int): Boolean = try {
        val ctor = android.hardware.display.DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
        val dm = ctor.newInstance(ShellContext())
        val m = android.hardware.display.DisplayManager::class.java.getMethod(
            "createVirtualDisplay", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Surface::class.java,
        )
        val vd = m.invoke(dm, "wds-mirror", w, h, 0, surface) as? VirtualDisplay
        if (vd != null && dpi > 0) runCatching { vd.resize(w, h, dpi) }
        mirrorVd = vd
        vd != null
    } catch (_: Throwable) {
        false
    }

    /** Android <= 13 (và một số máy cũ hơn): SurfaceControl.createDisplay + setDisplaySurface/Projection/LayerStack, như scrcpy bản cũ. */
    private fun mirrorViaSurfaceControl(surface: Surface, w: Int, h: Int, @Suppress("UNUSED_PARAMETER") dpi: Int): Boolean = try {
        val sc = Class.forName("android.view.SurfaceControl")
        val token = sc.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
            .invoke(null, "wds-mirror", false) as IBinder
        try {
            applySurfaceControl(token, surface, w, h)
            mirrorToken = token
            true
        } catch (e: Throwable) {
            runCatching { sc.getMethod("destroyDisplay", IBinder::class.java).invoke(null, token) }
            false
        }
    } catch (_: Throwable) {
        false
    }

    private fun applySurfaceControl(token: IBinder, surface: Surface?, w: Int, h: Int) {
        val sc = Class.forName("android.view.SurfaceControl")
        mirrorOutW = w
        mirrorOutH = h
        sc.getMethod("openTransaction").invoke(null)
        try {
            sc.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(null, token, surface)
            sc.getMethod("setDisplayProjection", IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java)
                .invoke(null, token, 0, Rect(0, 0, screenW, screenH), Rect(0, 0, w, h))
            sc.getMethod("setDisplayLayerStack", IBinder::class.java, Int::class.javaPrimitiveType).invoke(null, token, layerStack)
        } finally {
            sc.getMethod("closeTransaction").invoke(null)
        }
    }

    private fun releaseMirror() {
        synchronized(mirrorLock) {
            mirrorUp = false
            mirrorVd?.let { runCatching { it.release() } }
            mirrorVd = null
            mirrorToken?.let { t ->
                runCatching { Class.forName("android.view.SurfaceControl").getMethod("destroyDisplay", IBinder::class.java).invoke(null, t) }
            }
            mirrorToken = null
        }
    }

    /** Hết hạn mà app không gia hạn (app chết, rớt dịch vụ) thì tự dừng gương để không tốn GPU/pin vô ích. */
    private fun startMirrorWatchdog() {
        if (mirrorWatchdog?.isAlive == true) return
        mirrorWatchdog = Thread({
            while (mirrorUp) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (mirrorUp && SystemClock.uptimeMillis() > mirrorLeaseUntil) releaseMirror()
            }
        }, "mirror-lease").apply {
            isDaemon = true
            start()
        }
    }

    /** Context tối thiểu mang danh nghĩa shell (com.android.shell) để DisplayManager hỏi hệ thống tạo màn hình ảo. */
    private class ShellContext : ContextWrapper(null) {
        override fun getPackageName(): String = "com.android.shell"
        override fun getOpPackageName(): String = "com.android.shell"
        override fun getAttributionTag(): String? = null
        override fun getResources(): Resources = Resources.getSystem()
        override fun getApplicationContext(): Context = this
        override fun getDeviceId(): Int = 0
        override fun getAttributionSource(): android.content.AttributionSource =
            android.content.AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
    }

    override fun touchLockLease() {
        if (touchLockedNow) touchLeaseUntil = SystemClock.uptimeMillis() + TOUCH_LEASE_MS
    }

    /**
     * Khoá/mở khoá cảm ứng vật lý. Khoá: mở từng thiết bị cảm ứng rồi ioctl(EVIOCGRAB, 1) để kernel chỉ giao sự kiện cho ta
     * (ta không đọc, chỉ giữ) nên InputReader của hệ thống không còn thấy chạm thật. Chạm do app chèn đi qua
     * InputManager.injectInputEvent, không đi qua /dev/input nên vẫn hoạt động. Mở khoá = đóng các fd (kernel tự nhả grab);
     * tiến trình chết cũng tự nhả, nên không thể kẹt khoá vĩnh viễn.
     */
    private fun applyTouchLock(on: Boolean): Int {
        synchronized(touchLockObj) {
            if (!on) {
                for (f in grabbed) runCatching { f.close() }
                grabbed.clear()
                touchLockedNow = false
                return 0
            }
            if (touchLockedNow) {
                touchLeaseUntil = SystemClock.uptimeMillis() + TOUCH_LEASE_MS
                return 0
            }
            val nodes = findTouchNodes()
            if (nodes.isEmpty()) return 7
            if (!resolveIoctl()) return 8
            var opened = 0
            for (path in nodes) {
                val f = try {
                    java.io.FileInputStream(path)
                } catch (_: Throwable) {
                    continue
                }
                opened++
                if (grab(f.fd)) grabbed.add(f) else runCatching { f.close() }
            }
            if (opened == 0) return 9
            if (grabbed.isEmpty()) return 8
            touchLockedNow = true
            touchLeaseUntil = SystemClock.uptimeMillis() + TOUCH_LEASE_MS
            startTouchWatchdog()
            return 0
        }
    }

    private fun startTouchWatchdog() {
        if (touchWatchdog?.isAlive == true) return
        touchWatchdog = Thread({
            while (touchLockedNow) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (touchLockedNow && SystemClock.uptimeMillis() > touchLeaseUntil) applyTouchLock(false)
            }
        }, "touch-lease").apply {
            isDaemon = true
            start()
        }
    }

    /** ioctlInt của libcore (ẩn): Android 11+ là (fd, cmd), cũ hơn là (fd, cmd, Int32Ref). Cả hai đều truyền con trỏ khác null. */
    private fun resolveIoctl(): Boolean {
        if (ioctlMethod != null) return true
        return try {
            val os = Class.forName("libcore.io.Libcore").getField("os").get(null) ?: return false
            val m = Class.forName("libcore.io.Os").methods.firstOrNull { it.name == "ioctlInt" } ?: return false
            if (m.parameterTypes.size == 3) {
                ioctlRefCtor = m.parameterTypes[2].getConstructor(Int::class.javaPrimitiveType)
            }
            m.isAccessible = true
            ioctlOs = os
            ioctlMethod = m
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun grab(fd: java.io.FileDescriptor): Boolean {
        val m = ioctlMethod ?: return false
        return try {
            if (m.parameterTypes.size == 3) m.invoke(ioctlOs, fd, EVIOCGRAB, ioctlRefCtor!!.newInstance(1))
            else m.invoke(ioctlOs, fd, EVIOCGRAB)
            true
        } catch (_: Throwable) {
            false // EBUSY (đã có ai giữ), EPERM/EACCES (SELinux)...
        }
    }

    /**
     * Đường dẫn /dev/input/eventN của (các) màn hình cảm ứng, đọc từ /proc/bus/input/devices. Màn hình cảm ứng có
     * INPUT_PROP_DIRECT (bit 1 của "B: PROP="); kernel cũ không in PROP thì dựa vào tên. Bỏ qua bút (e-pen).
     */
    private fun findTouchNodes(): List<String> =
        findByGetevent().ifEmpty { findByProc() }

    /** `getevent -lp` đọc thẳng từng /dev/input/eventN nên chạy được cả khi SELinux cấm shell đọc /proc/bus/input. */
    private fun findByGetevent(): List<String> = try {
        val p = ProcessBuilder("getevent", "-lp").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        text.split("add device ").mapNotNull { block ->
            val path = Regex("/dev/input/event\\d+").find(block.lineSequence().first())?.value
            val lower = block.lowercase()
            val pen = lower.contains("e-pen") || lower.contains("stylus") || lower.contains("fingerprint")
            if (path != null && !pen && block.contains("ABS_MT_POSITION_X") && block.contains("INPUT_PROP_DIRECT")) path else null
        }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun findByProc(): List<String> {
        val out = ArrayList<String>()
        try {
            val text = java.io.File("/proc/bus/input/devices").readText()
            for (block in text.split("\n\n")) {
                var name = ""
                var event: String? = null
                var prop: Long? = null
                for (line in block.lines()) {
                    when {
                        line.startsWith("N: Name=") -> name = line.substringAfter("=").trim().trim('"')
                        line.startsWith("H: Handlers=") ->
                            event = line.substringAfter("=").trim().split(Regex("\\s+")).firstOrNull { it.startsWith("event") }
                        line.startsWith("B: PROP=") ->
                            prop = line.substringAfter("=").trim().split(Regex("\\s+")).lastOrNull()?.toLongOrNull(16)
                    }
                }
                val ev = event ?: continue
                val lower = name.lowercase()
                if (lower.contains("e-pen") || lower.contains("stylus") || lower.contains("fingerprint")) continue
                val direct = prop?.let { it and 2L != 0L }
                val looksTouch = TOUCH_NAME.containsMatchIn(lower)
                if (direct == true || (direct == null && looksTouch)) out.add("/dev/input/$ev")
            }
        } catch (_: Throwable) {
            // Không đọc được: coi như không thấy thiết bị (mã 7).
        }
        return out
    }

    private fun applyPower(off: Boolean): Int {
        synchronized(powerLock) {
            val e = resolveDisplay()
            if (e != 0) return e
            val mode = if (off) POWER_MODE_OFF else POWER_MODE_NORMAL
            var ok = false
            for (t in displayTokens.orEmpty()) {
                try {
                    setPowerMode?.invoke(null, t, mode)
                    ok = true
                } catch (_: Throwable) {
                    // Thử màn hình kế tiếp (máy gập có nhiều màn hình vật lý).
                }
            }
            if (!ok) return 6
            screenOffNow = off
            if (off) {
                leaseUntil = SystemClock.uptimeMillis() + LEASE_MS
                startWatchdog()
            }
            return 0
        }
    }

    /** Hết hạn mà app không gia hạn (rớt mạng, app chết) thì tự bật màn hình lại. */
    private fun startWatchdog() {
        if (watchdog?.isAlive == true) return
        watchdog = Thread({
            while (screenOffNow) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (screenOffNow && SystemClock.uptimeMillis() > leaseUntil) applyPower(false)
            }
        }, "screen-lease").apply {
            isDaemon = true
            start()
        }
    }

    /** 0 = ok. Làm giống scrcpy: SurfaceControl (Android 10-13) hoặc DisplayControl nạp từ services.jar (Android 14+). */
    private fun resolveDisplay(): Int {
        if (displayTokens != null) return 0
        val sc = try {
            Class.forName("android.view.SurfaceControl")
        } catch (_: Throwable) {
            return 4
        }
        val setter = try {
            sc.getMethod("setDisplayPowerMode", IBinder::class.java, Int::class.javaPrimitiveType)
        } catch (_: Throwable) {
            return 5
        }
        val list = ArrayList<IBinder>()
        try {
            val owner: Class<*> = when {
                sc.declaredMethods.any { it.name == "getPhysicalDisplayIds" } -> sc
                Build.VERSION.SDK_INT >= 34 -> loadDisplayControl()
                else -> throw NoSuchMethodException()
            }
            val ids = owner.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            val token = owner.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
            for (id in ids) (token.invoke(null, id) as? IBinder)?.let { list.add(it) }
        } catch (_: Throwable) {
            // Rơi xuống màn hình trong.
        }
        if (list.isEmpty()) {
            try {
                val t = try {
                    sc.getMethod("getInternalDisplayToken").invoke(null)
                } catch (_: NoSuchMethodException) {
                    sc.getMethod("getBuiltInDisplay", Int::class.javaPrimitiveType).invoke(null, 0)
                }
                (t as? IBinder)?.let { list.add(it) }
            } catch (_: Throwable) {
            }
        }
        if (list.isEmpty()) return 4
        setPowerMode = setter
        displayTokens = list
        return 0
    }

    private fun loadDisplayControl(): Class<*> {
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val create = factory.getDeclaredMethod(
            "createClassLoader", String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
        )
        val loader = create.invoke(
            null, "/system/framework/services.jar", null, null, ClassLoader.getSystemClassLoader(), 0, true, null,
        ) as ClassLoader
        val cls = loader.loadClass("com.android.server.display.DisplayControl")
        val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        load.isAccessible = true
        load.invoke(Runtime.getRuntime(), cls, "android_servers")
        return cls
    }

    override fun touch(action: Int, slot: Int, nx: Float, ny: Float) {
        if (initError != 0 || slot !in 0 until MAX || nx.isNaN() || ny.isNaN()) return
        synchronized(lock) {
            val now = SystemClock.uptimeMillis()
            val x = nx.coerceIn(0f, 1f) * (screenW - 1)
            val y = ny.coerceIn(0f, 1f) * (screenH - 1)
            when (action) {
                A_DOWN -> {
                    ptrs.firstOrNull { it.id == slot }?.let { release(it, now) } // lệnh nhả trước đó bị mất
                    if (ptrs.size >= MAX) return
                    if (ptrs.isEmpty()) {
                        downTime = now
                        refreshSize() // máy có thể đã xoay từ lần chạm trước
                    }
                    ptrs.add(Ptr(slot, x, y))
                    val idx = ptrs.size - 1
                    send(if (idx == 0) MotionEvent.ACTION_DOWN else pointerAction(MotionEvent.ACTION_POINTER_DOWN, idx), now)
                }
                A_MOVE -> {
                    val p = ptrs.firstOrNull { it.id == slot } ?: return
                    if (p.x == x && p.y == y) return
                    p.x = x
                    p.y = y
                    send(MotionEvent.ACTION_MOVE, now)
                }
                A_UP -> {
                    val p = ptrs.firstOrNull { it.id == slot } ?: return
                    p.x = x
                    p.y = y
                    release(p, now)
                }
                A_CANCEL -> {
                    val p = ptrs.firstOrNull { it.id == slot } ?: return
                    release(p, now)
                }
            }
        }
    }

    override fun cancelAll() {
        synchronized(lock) {
            if (ptrs.isEmpty()) return
            send(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis())
            ptrs.clear()
        }
    }

    override fun key(keyCode: Int) {
        if (initError != 0) return
        if (keyCode != KeyEvent.KEYCODE_BACK && keyCode != KeyEvent.KEYCODE_HOME && keyCode != KeyEvent.KEYCODE_APP_SWITCH) return
        val now = SystemClock.uptimeMillis()
        for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val e = KeyEvent(now, now, a, keyCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            dispatch(e)
        }
    }

    private fun release(p: Ptr, now: Long) {
        val idx = ptrs.indexOf(p)
        if (idx < 0) return
        send(if (ptrs.size == 1) MotionEvent.ACTION_UP else pointerAction(MotionEvent.ACTION_POINTER_UP, idx), now)
        ptrs.remove(p)
    }

    private fun pointerAction(base: Int, index: Int): Int = base or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private fun send(action: Int, now: Long) {
        val n = ptrs.size
        if (n == 0) return
        for (i in 0 until n) {
            val p = ptrs[i]
            props[i].clear()
            props[i].id = p.id
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER
            coords[i].clear()
            coords[i].x = p.x
            coords[i].y = p.y
            coords[i].pressure = 1f
            coords[i].size = 1f
        }
        val ev = MotionEvent.obtain(
            downTime, now, action, n, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            dispatch(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun dispatch(ev: InputEvent) {
        try {
            inject?.invoke(inputMgr, ev, INJECT_ASYNC)
        } catch (_: Throwable) {
            // Lỗi chèn một sự kiện không được làm sập tiến trình; sự kiện kế tiếp vẫn thử lại.
        }
    }

    private companion object {
        const val MAX = 6 // khớp Rc.MAX_POINTERS
        const val A_DOWN = 0
        const val A_MOVE = 1
        const val A_UP = 2
        const val A_CANCEL = 3
        const val INJECT_ASYNC = 0
        const val POWER_MODE_OFF = 0
        const val POWER_MODE_NORMAL = 2
        const val LEASE_MS = 15_000L
        const val TOUCH_LEASE_MS = 20_000L
        const val MIRROR_LEASE_MS = 15_000L
        const val ROUTE_FLAG_LOOP_BACK_RENDER = 3 // AudioMix: RENDER | LOOP_BACK (ẩn)
        const val REMOTE_SUBMIX = 8 // MediaRecorder.AudioSource.REMOTE_SUBMIX (ẩn)
        const val AUDIO_RATE = 48_000
        const val AUDIO_CHUNK = 4096
        const val DEFAULT_DPI = 320
        const val EVIOCGRAB = 0x40044590 // _IOW('E', 0x90, int)
        val TOUCH_NAME = Regex("touch|(^|[_ -])ts([_ -]|$)|fts|goodix|synaptics|elan|himax|nvt|novatek|atmel|melfas|stm")
    }
}
