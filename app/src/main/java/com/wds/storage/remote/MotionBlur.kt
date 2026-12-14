package com.wds.storage.remote

import androidx.annotation.StringRes
import com.wds.storage.R
import com.wds.storage.Loc
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Mức Motion Blur kiểu game do bên XEM chọn. [shutter] = độ dài vệt mờ so với quãng vật di chuyển giữa hai khung
 * (như tốc độ cửa trập trong game: 1,0 = mờ đúng bằng quãng đã di chuyển); 0 = tắt.
 */
enum class RcMotionBlur(val id: String, @StringRes val labelRes: Int, val shutter: Float) {
    OFF("off", R.string.off, 0f),
    LIGHT("light", R.string.light, 0.5f),
    MEDIUM("medium", R.string.medium, 1.0f),
    STRONG("strong", R.string.strong, 1.6f);

    val label: String get() = Loc.t(labelRes)

    companion object {
        fun byId(id: String?): RcMotionBlur = values().firstOrNull { it.id == id } ?: OFF
    }
}

/**
 * Motion Blur kiểu game, chạy hoàn toàn trên GPU của máy XEM (máy bị điều khiển không hay biết và không tốn thêm gì).
 * Bộ giải mã H.264 vẽ vào [input] (SurfaceTexture) thay vì vào SurfaceView. Mỗi khung mới đi qua ba bước:
 *  1. chép khung vào một texture thường (giữ khung trước để so);
 *  2. ƯỚC LƯỢNG CHUYỂN ĐỘNG: chia hình thành các ô 16x16 px, mỗi ô dò xem nội dung của nó đã nằm ở đâu ở khung trước
 *     (so khớp khối, thô rồi mịn dần, thiên về "đứng yên" để vùng phẳng/tĩnh không bị nhiễu) -> bản đồ vận tốc nhỏ;
 *  3. MỜ THEO HƯỚNG: mỗi điểm ảnh lấy trung bình 16 mẫu dọc theo vectơ vận tốc của nó (nhân [shutter]) rồi vẽ ra [output].
 * Vùng đứng yên (giao diện, chữ) giữ nguyên nét; chỉ phần đang chuyển động bị kéo mờ, không để lại bóng ma như trộn khung.
 * Game thật dùng vận tốc từ engine; ở đây chỉ có hình nên vận tốc là ước lượng.
 *
 * Máy yếu: mỗi khung được đo thời gian GPU thật ([glFinish]); nếu vượt [BUDGET_MS] thì TỰ GIẢM chi tiết theo 3 bậc
 * (ô ước lượng to gấp đôi/gấp bốn, ít mẫu mờ hơn) rồi cuối cùng bỏ hẳn hiệu ứng, chỉ vẽ thẳng khung như khi tắt. Chỉ giảm,
 * không tự tăng lại (đổi mức hoặc kết nối lại thì bắt đầu lại từ đầu). Mỗi lần giảm gọi [onLevel] để giao diện báo.
 */
class MotionBlur(
    private val output: Surface,
    private val w: Int,
    private val h: Int,
    private val shutter: Float,
    private val onLevel: (Int) -> Unit = {},
) : SurfaceTexture.OnFrameAvailableListener {
    private val thread = HandlerThread("wds-blur", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var released = false

    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var win: EGLSurface = EGL14.EGL_NO_SURFACE
    private var st: SurfaceTexture? = null
    private var oesTex = 0
    private val frameTex = IntArray(2)
    private val frameFbo = IntArray(2)
    private var velTex = 0
    private var velFbo = 0
    private val bw = (w + BLOCK - 1) / BLOCK
    private val bh = (h + BLOCK - 1) / BLOCK
    private var progCopy = 0
    private var progVel = 0
    private var progBlur = 0
    private var uCopyOes = 0
    private var uCopyMat = 0
    private var uVelCur = 0
    private var uVelPrev = 0
    private var uVelSize = 0
    private var uVelStride = 0
    private var uBlurFrame = 0
    private var uBlurVel = 0
    private var uBlurSize = 0
    private var uBlurShutter = 0
    private var uBlurMaxTaps = 0
    private var uBlurVelScale = 0
    private var latest = 0
    private var started = false

    /** 0 = đầy đủ; 1, 2 = giảm chi tiết; 3 = bỏ hiệu ứng (vẽ thẳng). Chỉ tăng. */
    private var level = 0
    private var framesAtLevel = 0
    private var emaMs = 0f
    private val texMatrix = FloatArray(16)
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f))
        position(0)
    }

    /** Surface để bộ giải mã vẽ vào. */
    lateinit var input: Surface
        private set

    init {
        var err: Throwable? = null
        val latch = CountDownLatch(1)
        handler.post {
            try {
                setup()
            } catch (t: Throwable) {
                err = t
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(2, TimeUnit.SECONDS) && err == null) err = IllegalStateException(Loc.t(R.string.gl_initialization_timed_out))
        val e = err
        if (e != null) {
            release()
            throw RuntimeException("MotionBlur: ${e.message}", e)
        }
    }

    private fun setup() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(dpy != EGL14.EGL_NO_DISPLAY) { "eglGetDisplay" }
        val ver = IntArray(2)
        check(EGL14.eglInitialize(dpy, ver, 0, ver, 1)) { "eglInitialize" }
        val attr = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val cfg = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(dpy, attr, 0, cfg, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
        ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        win = EGL14.eglCreateWindowSurface(dpy, cfg[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        check(win != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
        check(EGL14.eglMakeCurrent(dpy, win, win, ctx)) { "eglMakeCurrent" }
        EGL14.eglSwapInterval(dpy, 0)

        progCopy = program(VS, FS_COPY)
        uCopyOes = GLES20.glGetUniformLocation(progCopy, "uOes")
        uCopyMat = GLES20.glGetUniformLocation(progCopy, "uMat")
        progVel = program(VS, FS_VEL)
        uVelCur = GLES20.glGetUniformLocation(progVel, "uCurF")
        uVelPrev = GLES20.glGetUniformLocation(progVel, "uPrevF")
        uVelSize = GLES20.glGetUniformLocation(progVel, "uSize")
        uVelStride = GLES20.glGetUniformLocation(progVel, "uStride")
        progBlur = program(VS, FS_BLUR)
        uBlurFrame = GLES20.glGetUniformLocation(progBlur, "uFrame")
        uBlurVel = GLES20.glGetUniformLocation(progBlur, "uVel")
        uBlurSize = GLES20.glGetUniformLocation(progBlur, "uSize")
        uBlurShutter = GLES20.glGetUniformLocation(progBlur, "uShutter")
        uBlurMaxTaps = GLES20.glGetUniformLocation(progBlur, "uMaxTaps")
        uBlurVelScale = GLES20.glGetUniformLocation(progBlur, "uVelScale")

        quad.position(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(0)
        quad.position(2)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(1)

        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        oesTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        texParams(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val s = SurfaceTexture(oesTex)
        s.setDefaultBufferSize(w, h)
        s.setOnFrameAvailableListener(this, handler)
        st = s
        input = Surface(s)

        GLES20.glGenTextures(2, frameTex, 0)
        GLES20.glGenFramebuffers(2, frameFbo, 0)
        for (i in 0..1) target(frameTex[i], frameFbo[i], w, h)
        val v = IntArray(1)
        GLES20.glGenTextures(1, v, 0)
        velTex = v[0]
        val f = IntArray(1)
        GLES20.glGenFramebuffers(1, f, 0)
        velFbo = f[0]
        target(velTex, velFbo, bw, bh)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    /** Tạo texture RGBA [tw]x[th] và gắn làm đích vẽ của [fbo]. */
    private fun target(tex: Int, fbo: Int, tw: Int, th: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        texParams(GLES20.GL_TEXTURE_2D)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "framebuffer" }
    }

    private fun texParams(target: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun program(vs: String, fs: String): Int {
        val v = shader(GLES20.GL_VERTEX_SHADER, vs)
        val f = shader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glBindAttribLocation(p, 0, "aPos")
        GLES20.glBindAttribLocation(p, 1, "aUv")
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: ${GLES20.glGetProgramInfoLog(p)}" }
        return p
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: ${GLES20.glGetShaderInfoLog(s)}" }
        return s
    }

    /** Chạy trên luồng GL: bộ giải mã vừa vẽ xong một khung. */
    override fun onFrameAvailable(s: SurfaceTexture) {
        if (released) return
        try {
            s.updateTexImage()
            s.getTransformMatrix(texMatrix)
            render(!started)
            started = true
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.frame_drawing_error, e.javaClass.simpleName, e.message))
        }
    }

    private fun render(first: Boolean) {
        val t0 = System.nanoTime()
        if (level >= MAX_LEVEL) passthrough() else full(first)
        if (level < MAX_LEVEL) govern(t0)
    }

    /** Đo thời gian thật của khung vừa vẽ; chậm hơn ngân sách thì giảm một bậc. */
    private fun govern(t0: Long) {
        GLES20.glFinish()
        val ms = (System.nanoTime() - t0) / 1_000_000f
        framesAtLevel++
        if (framesAtLevel <= WARMUP_FRAMES) return // vài khung đầu: trình biên dịch shader và bộ nhớ đệm còn nguội
        val n = framesAtLevel - WARMUP_FRAMES
        emaMs = if (n == 1) ms else emaMs * 0.8f + ms * 0.2f
        if (n >= MEASURE_FRAMES && emaMs > BUDGET_MS) {
            level++
            framesAtLevel = 0
            Log.w(TAG, Loc.t(R.string.the_viewing_device_s_gpu_is, emaMs.toInt(), level))
            onLevel(level)
        }
    }

    /** Bỏ hiệu ứng: vẽ thẳng khung đã giải mã ra màn hình trong một lượt. */
    private fun passthrough() {
        val size = IntArray(2)
        EGL14.eglQuerySurface(dpy, win, EGL14.EGL_WIDTH, size, 0)
        EGL14.eglQuerySurface(dpy, win, EGL14.EGL_HEIGHT, size, 1)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, size[0], size[1])
        GLES20.glUseProgram(progCopy)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniform1i(uCopyOes, 0)
        GLES20.glUniformMatrix4fv(uCopyMat, 1, false, texMatrix, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGL14.eglSwapBuffers(dpy, win)
    }

    private fun full(first: Boolean) {
        val nw = 1 - latest
        copyInto(nw)
        if (first) copyInto(latest) // chưa có khung trước: lấy chính nó, vận tốc = 0

        // Bậc càng cao thì ô ước lượng càng to (rẻ hơn nhiều) và càng ít mẫu mờ.
        val div = 1 shl level // 1, 2, 4
        val vbw = maxOf(1, bw / div)
        val vbh = maxOf(1, bh / div)
        val maxTaps = when (level) {
            0 -> 8f
            1 -> 6f
            else -> 4f
        }

        // Bước 2: bản đồ vận tốc (mỗi điểm = một ô BLOCK*div px).
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, velFbo)
        GLES20.glViewport(0, 0, vbw, vbh)
        GLES20.glUseProgram(progVel)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTex[nw])
        GLES20.glUniform1i(uVelCur, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTex[latest])
        GLES20.glUniform1i(uVelPrev, 1)
        GLES20.glUniform2f(uVelSize, w.toFloat(), h.toFloat())
        GLES20.glUniform1f(uVelStride, 8f * div)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // Bước 3: mờ theo hướng rồi vẽ ra màn hình.
        val size = IntArray(2)
        EGL14.eglQuerySurface(dpy, win, EGL14.EGL_WIDTH, size, 0)
        EGL14.eglQuerySurface(dpy, win, EGL14.EGL_HEIGHT, size, 1)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, size[0], size[1])
        GLES20.glUseProgram(progBlur)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTex[nw])
        GLES20.glUniform1i(uBlurFrame, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, velTex)
        GLES20.glUniform1i(uBlurVel, 1)
        GLES20.glUniform2f(uBlurSize, w.toFloat(), h.toFloat())
        GLES20.glUniform1f(uBlurShutter, shutter)
        GLES20.glUniform1f(uBlurMaxTaps, maxTaps)
        GLES20.glUniform2f(uBlurVelScale, vbw.toFloat() / bw, vbh.toFloat() / bh)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGL14.eglSwapBuffers(dpy, win)

        // Nhả các khe texture để khung sau vẽ vào texture nào cũng không bị coi là đang đọc chính nó.
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        latest = nw
    }

    /** Bước 1: chép khung hiện tại (texture ngoài, đã xoay đúng chiều) vào texture thường số [idx]. */
    private fun copyInto(idx: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameFbo[idx])
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(progCopy)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniform1i(uCopyOes, 0)
        GLES20.glUniformMatrix4fv(uCopyMat, 1, false, texMatrix, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun teardown() {
        runCatching { st?.setOnFrameAvailableListener(null) }
        runCatching { if (::input.isInitialized) input.release() }
        runCatching { st?.release() }
        if (dpy != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (win != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, win)
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
            EGL14.eglTerminate(dpy)
        }
        EGL14.eglReleaseThread()
    }

    /**
     * Giải phóng và CHỜ xong: [output] chỉ nối được với một nguồn vẽ tại một thời điểm, nên phải nhả hẳn thì bộ giải mã
     * mới vẽ thẳng vào SurfaceView được (khi tắt Motion Blur) hoặc SurfaceView mới được huỷ.
     */
    fun release() {
        if (released) return
        released = true
        handler.removeCallbacksAndMessages(null)
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                teardown()
            } finally {
                latch.countDown()
            }
        }
        if (posted) latch.await(1, TimeUnit.SECONDS)
        thread.quitSafely()
    }

    private companion object {
        const val TAG = "MotionBlur"

        /** Cạnh một ô ước lượng chuyển động ở bậc 0 (px của hình nguồn); bậc 1, 2 gấp đôi, gấp bốn. */
        const val BLOCK = 32

        /** Ngân sách GPU cho một khung (ms): vượt thì giảm bậc. Nhỏ hơn nhiều so với 33 ms của luồng 30 fps để còn chỗ cho bộ giải mã và hệ thống. */
        const val BUDGET_MS = 12f
        const val WARMUP_FRAMES = 3
        const val MEASURE_FRAMES = 8
        const val MAX_LEVEL = 3

        const val VS = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            uniform mat4 uMat;
            varying vec2 vUv;
            varying vec2 vCur;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vUv = aUv;
                vCur = (uMat * vec4(aUv, 0.0, 1.0)).xy;
            }
        """

        const val FS_COPY = """#extension GL_OES_EGL_image_external : require
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vCur;
            uniform samplerExternalOES uOes;
            void main() {
                gl_FragColor = texture2D(uOes, vCur);
            }
        """

        /**
         * So khớp khối: với ô này, tìm độ lệch o (px) sao cho vùng 3x3 mẫu quanh tâm ô ở khung hiện tại giống vùng cách o ở
         * khung trước nhất. Dò theo kiểu "ba bước" (bước 32, 16, 8, 4, 2, 1 px; mỗi bước 8 ứng viên quanh điểm tốt nhất, tầm
         * +-63 px): chỉ ~50 ứng viên thay vì hàng trăm. Có phạt nhẹ theo độ lớn của o và phải thắng "đứng yên" rõ rệt mới nhận,
         * nên vùng tĩnh/phẳng cho vận tốc 0. Kết quả mã hoá vào RG: v / 128 + 0.5.
         */
        const val FS_VEL = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vUv;
            uniform sampler2D uCurF;
            uniform sampler2D uPrevF;
            uniform vec2 uSize;
            uniform float uStride;
            float cv[9];
            float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
            float sad(vec2 o) {
                float s = 0.0;
                for (int a = 0; a < 3; a++) {
                    for (int b = 0; b < 3; b++) {
                        vec2 p = vec2(float(b) - 1.0, float(a) - 1.0) * uStride;
                        s += abs(cv[a * 3 + b] - luma(texture2D(uPrevF, vUv + (p + o) / uSize).rgb));
                    }
                }
                return s;
            }
            void main() {
                for (int a = 0; a < 3; a++) {
                    for (int b = 0; b < 3; b++) {
                        vec2 p = vec2(float(b) - 1.0, float(a) - 1.0) * uStride;
                        cv[a * 3 + b] = luma(texture2D(uCurF, vUv + p / uSize).rgb);
                    }
                }
                float zeroCost = sad(vec2(0.0));
                float bc = zeroCost;
                vec2 best = vec2(0.0);
                float stp = 32.0;
                for (int k = 0; k < 6; k++) {
                    vec2 center = best;
                    for (int j = -1; j <= 1; j++) {
                        for (int i = -1; i <= 1; i++) {
                            if (i == 0 && j == 0) continue;
                            vec2 o = center + vec2(float(i), float(j)) * stp;
                            float c = sad(o) + 0.004 * length(o);
                            if (c < bc) { bc = c; best = o; }
                        }
                    }
                    stp *= 0.5;
                }
                if (bc > zeroCost * 0.85) best = vec2(0.0);
                gl_FragColor = vec4(clamp(best / 128.0 + 0.5, 0.0, 1.0), 0.0, 1.0);
            }
        """

        /** Mờ theo hướng: số mẫu tự co theo độ dài vệt (2 px/mẫu), tối đa [uMaxTaps] (8/6/4 theo bậc); vệt < 0,75 px thì không mờ. */
        const val FS_BLUR = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vUv;
            uniform sampler2D uFrame;
            uniform sampler2D uVel;
            uniform vec2 uSize;
            uniform float uShutter;
            uniform float uMaxTaps;
            uniform vec2 uVelScale;
            void main() {
                vec2 v = (texture2D(uVel, vUv * uVelScale).rg - 0.5) * 128.0;
                float len = length(v) * uShutter;
                if (len < 0.75) {
                    gl_FragColor = texture2D(uFrame, vUv);
                    return;
                }
                vec2 d = v * uShutter / uSize;
                float taps = clamp(ceil(len / 2.0) + 1.0, 2.0, uMaxTaps);
                vec4 sum = vec4(0.0);
                for (int i = 0; i < 8; i++) {
                    if (float(i) >= taps) break;
                    float t = float(i) / (taps - 1.0) - 0.5;
                    sum += texture2D(uFrame, vUv + d * t);
                }
                gl_FragColor = sum / taps;
            }
        """
    }
}
