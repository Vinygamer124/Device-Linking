package io.github.liquidglass.internal

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.TextureView

/**
 * One thread and one EGL context for every glass surface in the process. The context is created on
 * first use and destroyed when the last surface goes away. All members are confined to [handler].
 */
internal object GlRenderThread {
    private val thread by lazy { HandlerThread("LiquidGlass-GL").apply { start() } }
    val handler: Handler by lazy { Handler(thread.looper) }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var programs: GlPrograms? = null
    private var users = 0

    fun createSurface(texture: SurfaceTexture): Pair<EGLSurface, GlPrograms> {
        if (context == EGL14.EGL_NO_CONTEXT) createContext()
        val surface = EGL14.eglCreateWindowSurface(display, config, texture, intArrayOf(EGL14.EGL_NONE), 0)
        check(surface != null && surface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
        users++
        makeCurrent(surface)
        val shared = programs ?: GlPrograms().also { programs = it }
        return surface to shared
    }

    fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
    }

    fun swap(surface: EGLSurface) {
        EGL14.eglSwapBuffers(display, surface)
    }

    fun destroySurface(surface: EGLSurface) {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        if (--users == 0) destroyContext()
    }

    private fun createContext() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "No RGBA8888 EGL config"
        }
        config = configs[0]
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
    }

    private fun destroyContext() {
        // Programs are destroyed together with the context that owns them.
        programs = null
        EGL14.eglDestroyContext(display, context)
        context = EGL14.EGL_NO_CONTEXT
    }
}

/** Renders one glass pane into a [TextureView]. Public methods are called on the main thread. */
internal class GlassSurface(
    private val onFirstFrame: () -> Unit,
    private val onFailure: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private val gl = GlRenderThread.handler

    // GL thread state.
    private var eglSurface: EGLSurface? = null
    private var pipeline: GlPipeline? = null
    private var uniforms: OpticsUniforms? = null
    private var pending: Bitmap? = null
    private var latest: Bitmap? = null // Re-uploaded if the TextureView surface is recreated.
    private var originX = 0f
    private var originY = 0f
    private var backdropWidth = 0
    private var backdropHeight = 0
    private var bufferWidth = 0
    private var bufferHeight = 0
    private var presented = false

    private val render = Runnable { renderNow() }

    fun setUniforms(value: OpticsUniforms) {
        gl.post {
            uniforms = value
            schedule()
        }
    }

    /** [bitmap] must be a software ARGB_8888 bitmap that is not modified afterwards. */
    fun setBackdrop(bitmap: Bitmap, x: Float, y: Float, paneWidth: Int, paneHeight: Int) {
        gl.post {
            pending = bitmap
            latest = bitmap
            originX = x
            originY = y
            backdropWidth = paneWidth
            backdropHeight = paneHeight
            schedule()
        }
    }

    private fun schedule() {
        gl.removeCallbacks(render)
        gl.post(render)
    }

    private fun renderNow() {
        val surface = eglSurface ?: return
        val pipe = pipeline ?: return
        val values = uniforms ?: return
        // Wait until the buffer and the uniforms agree on the size.
        if ((values.width + values.merge.pad * 2).toInt() != bufferWidth ||
            (values.height + values.merge.pad * 2).toInt() != bufferHeight
        ) return
        // Không chờ ảnh nền đúng cỡ: khi kính đang dãn/thu, việc chụp chậm hơn nhịp vẽ, chờ sẽ làm
        // khung hình cũ bị kéo méo. Vẽ ngay với ảnh nền gần nhất, ảnh mới tới thì thay.
        if (backdropWidth == 0 || backdropHeight == 0) return
        runGuarded {
            GlRenderThread.makeCurrent(surface)
            pending?.let(pipe::upload)
            pending = null
            if (pipe.draw(values, originX, originY)) {
                GlRenderThread.swap(surface)
                if (!presented) {
                    presented = true
                    main.post(onFirstFrame)
                }
            }
        }
    }

    private inline fun runGuarded(block: () -> Unit) {
        try {
            block()
        } catch (error: RuntimeException) {
            Log.e("LiquidGlass", "OpenGL rendering failed, using the tint fallback", error)
            main.post(onFailure)
        }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        gl.post {
            bufferWidth = width
            bufferHeight = height
            runGuarded {
                val (surface, programs) = GlRenderThread.createSurface(texture)
                eglSurface = surface
                pipeline = GlPipeline(programs)
                pending = latest
                schedule()
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        gl.post {
            bufferWidth = width
            bufferHeight = height
            schedule()
            // Một số máy vẫn cấp bộ đệm cỡ cũ cho lần swap đầu: vẽ lại để không kẹt khung kéo giãn.
            gl.postDelayed(render, 64)
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        gl.post {
            gl.removeCallbacks(render)
            eglSurface?.let {
                runGuarded {
                    GlRenderThread.makeCurrent(it)
                    pipeline?.release()
                }
                GlRenderThread.destroySurface(it)
            }
            eglSurface = null
            pipeline = null
            pending = null
            presented = false
            texture.release()
        }
        // The GL thread releases the texture once EGL has let go of it.
        return false
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}
