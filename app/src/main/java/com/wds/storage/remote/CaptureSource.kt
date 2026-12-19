package com.wds.storage.remote

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.util.Log
import android.view.Surface
import com.wds.storage.priv.ShizukuGate

/**
 * Nguồn hình cho [ScreenCapture]: nơi tạo "màn hình ảo" soi màn hình thật và đổ vào Surface của bộ mã hoá.
 * Có hai nguồn: [ProjectionSource] (người dùng đã bấm đồng ý hộp thoại hệ thống) và [ShizukuMirrorSource]
 * (tiến trình shell do Shizuku dựng, KHÔNG hộp thoại).
 */
interface CaptureSource {
    /** Có MediaProjection thì mới thu được tiếng hệ thống ([PlaybackAudio]); nguồn Shizuku trả null (chỉ có hình). */
    val projection: MediaProjection?

    /** Nguồn tiếng đi kèm hình: MediaProjection -> AudioPlaybackCapture; Shizuku -> REMOTE_SUBMIX trong tiến trình shell. null = không có tiếng. */
    fun audioSource(): PcmSource? = null

    /** Gọi một lần trên luồng [handler]. [onLost] báo nguồn không dùng được nữa (người dùng dừng chia sẻ, Shizuku chết, tắt đồng thuận). */
    fun start(handler: Handler, onLost: () -> Unit)

    /** Tạo (lần đầu hoặc sau [suspend]) hoặc cập nhật màn hình ảo cho cỡ + Surface mới. false nếu không được. */
    fun attach(w: Int, h: Int, dpi: Int, surface: Surface, handler: Handler): Boolean

    /** Ngắt/gắn lại đầu ra để hệ thống vẽ lại một khung ("nudge"); null = ngắt. Chỉ dùng khi đã [attach]. */
    fun setSurface(surface: Surface?)

    /** Ngừng sinh khung để máy nguội; sau đó [attach] lại là chạy tiếp. */
    fun suspend()

    /** Kết thúc hẳn. */
    fun release()
}

/** Nguồn MediaProjection: mỗi token chỉ tạo được MỘT VirtualDisplay (Android 14+), nên tạm dừng chỉ ngắt Surface, không huỷ. */
class ProjectionSource(private val mp: MediaProjection) : CaptureSource {
    override val projection: MediaProjection get() = mp
    override fun audioSource(): PcmSource? = if (android.os.Build.VERSION.SDK_INT >= 29) ProjectionPcm(mp) else null
    private var display: VirtualDisplay? = null

    override fun start(handler: Handler, onLost: () -> Unit) {
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = onLost() // người dùng bấm dừng chia sẻ trong hệ thống, hoặc hệ thống thu hồi quyền
        }, handler)
    }

    override fun attach(w: Int, h: Int, dpi: Int, surface: Surface, handler: Handler): Boolean = try {
        val d = display
        if (d == null) {
            display = mp.createVirtualDisplay(
                "wds-remote", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, handler,
            )
        } else {
            d.resize(w, h, dpi)
            d.surface = surface
        }
        true
    } catch (e: Exception) {
        Log.w("ProjectionSource", "attach: ${e.message}")
        false
    }

    override fun setSurface(surface: Surface?) {
        runCatching { display?.surface = surface }
    }

    override fun suspend() = setSurface(null)

    override fun release() {
        runCatching { display?.release() }
        display = null
        runCatching { mp.stop() }
    }
}

/**
 * Nguồn Shizuku: PrivService (uid shell) tạo màn hình ảo như scrcpy, nên KHÔNG có hộp thoại ghi màn hình.
 * Mỗi 5 giây gia hạn "hợp đồng" gương ([IPrivService.mirrorLease]); app chết thì PrivService tự dừng gương sau 15 giây.
 * Công tắc đồng thuận [ShizukuGate.mirrorService] được hỏi lại ở mỗi nhịp: chủ máy tắt công tắc là dừng ngay.
 */
class ShizukuMirrorSource(private val gate: ShizukuGate) : CaptureSource {
    override val projection: MediaProjection? = null
    override fun audioSource(): PcmSource? = ShizukuPcm(gate)
    private var up = false
    private var handler: Handler? = null
    @Volatile private var released = false
    private var onLost: (() -> Unit)? = null

    private val beat = object : Runnable {
        override fun run() {
            if (released) return
            val s = gate.mirrorService()
            if (s == null) {
                onLost?.invoke()
                return
            }
            if (up) {
                try {
                    s.mirrorLease()
                } catch (_: Exception) {
                    onLost?.invoke()
                    return
                }
            }
            handler?.postDelayed(this, BEAT_MS)
        }
    }

    override fun start(handler: Handler, onLost: () -> Unit) {
        this.handler = handler
        this.onLost = onLost
        handler.postDelayed(beat, BEAT_MS)
    }

    override fun attach(w: Int, h: Int, dpi: Int, surface: Surface, handler: Handler): Boolean {
        val s = gate.mirrorService() ?: return false
        val code = try {
            if (up) s.updateMirror(surface, w, h, dpi) else s.startMirror(surface, w, h, dpi)
        } catch (e: Exception) {
            Log.w(TAG, "attach: ${e.message}")
            -1
        }
        if (code == 0) up = true else Log.w(TAG, "mirror code=$code")
        return code == 0
    }

    override fun setSurface(surface: Surface?) {
        if (!up) return
        runCatching { gate.mirrorService()?.updateMirror(surface, 0, 0, 0) }
    }

    override fun suspend() {
        if (!up) return
        up = false
        runCatching { gate.mirrorService()?.stopMirror() }
    }

    override fun release() {
        released = true
        handler?.removeCallbacks(beat)
        up = false
        // Dừng cả khi công tắc vừa tắt: dùng chính dịch vụ đã bind, không đi qua cổng đồng thuận.
        runCatching { gate.mirrorServiceForStop()?.stopMirror() }
    }

    private companion object {
        const val TAG = "ShizukuMirrorSource"
        const val BEAT_MS = 5_000L
    }
}
