package io.github.liquidglass.internal

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** A linked program with cached uniform locations. Requires a current GL context. */
internal class GlProgram(fragment: String) {
    private val id = GLES20.glCreateProgram()
    private val locations = HashMap<String, Int>()

    init {
        val vertexShader = compile(GLES20.GL_VERTEX_SHADER, Shaders.VERTEX)
        val fragmentShader = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
        GLES20.glAttachShader(id, vertexShader)
        GLES20.glAttachShader(id, fragmentShader)
        GLES20.glBindAttribLocation(id, 0, "aPosition")
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "Program link failed: ${GLES20.glGetProgramInfoLog(id)}" }
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    fun use() = GLES20.glUseProgram(id)

    fun set(name: String, vararg values: Float) {
        val location = locations.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }
        when (values.size) {
            1 -> GLES20.glUniform1f(location, values[0])
            2 -> GLES20.glUniform2f(location, values[0], values[1])
            3 -> GLES20.glUniform3f(location, values[0], values[1], values[2])
            4 -> GLES20.glUniform4f(location, values[0], values[1], values[2], values[3])
        }
    }

    fun release() = GLES20.glDeleteProgram(id)
}

/** Programs shared by every surface of one GL context. */
internal class GlPrograms {
    val lens = GlProgram(Shaders.glsl)
    val blur = GlProgram(Shaders.BLUR)
    val reduce = GlProgram(Shaders.REDUCE)

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    fun drawQuad() {
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun release() {
        lens.release()
        blur.release()
        reduce.release()
    }
}

private fun createTexture(): Int {
    val ids = IntArray(1)
    GLES20.glGenTextures(1, ids, 0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    return ids[0]
}

private class Target(val width: Int, val height: Int) {
    val texture = createTexture()
    private val framebuffer = IntArray(1)

    init {
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null,
        )
        GLES20.glGenFramebuffers(1, framebuffer, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texture, 0,
        )
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
            "Incomplete framebuffer ${width}x$height"
        }
    }

    fun bind() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
        GLES20.glViewport(0, 0, width, height)
    }

    fun release() {
        GLES20.glDeleteFramebuffers(1, framebuffer, 0)
        GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
    }
}

/**
 * Per-surface GPU resources: the captured backdrop and its blurred copy. The blur is recomputed
 * only when the backdrop or the radius changes, so press animations cost one lens pass.
 */
internal class GlPipeline(private val programs: GlPrograms) {
    private var source = 0
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var reduced: List<Target> = emptyList()
    private var passes: Pair<Target, Target>? = null
    private var preparedSigma = -1f
    private var dirty = true

    fun upload(bitmap: Bitmap) {
        if (source == 0) source = createTexture()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, source)
        if (bitmap.width == sourceWidth && bitmap.height == sourceHeight) {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        } else {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            sourceWidth = bitmap.width
            sourceHeight = bitmap.height
            releaseTargets()
        }
        dirty = true
    }

    /** Draws the glass into the currently bound surface. Returns `false` before the first upload. */
    fun draw(uniforms: OpticsUniforms, originX: Float, originY: Float, framebuffer: Int = 0): Boolean {
        if (source == 0) return false
        val backdrop = prepare(uniforms.blurSigma)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
        val pad = uniforms.merge.pad
        val viewHeight = uniforms.height + pad * 2
        GLES20.glViewport(0, 0, (uniforms.width + pad * 2).toInt(), viewHeight.toInt())
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val lens = programs.lens
        lens.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, backdrop)
        uniforms.forEach { name, values -> lens.set(name, *values) }
        lens.set("uViewHeight", viewHeight)
        lens.set("uOrigin", originX + pad, originY + pad)
        lens.set("uTexSize", sourceWidth.toFloat(), sourceHeight.toFloat())
        programs.drawQuad()
        return true
    }

    private fun prepare(sigma: Float): Int {
        if (sigma <= 0f) return source
        if (!dirty && sigma == preparedSigma) return checkNotNull(passes).second.texture
        val factor = blurReduction(sigma)
        if (sigma != preparedSigma) releaseTargets()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)

        if (reduced.isEmpty() && factor > 1) {
            reduced = generateSequence(2) { it * 2 }
                .takeWhile { it <= factor }
                .map { Target((sourceWidth + it - 1) / it, (sourceHeight + it - 1) / it) }
                .toList()
        }
        var input = source
        var width = sourceWidth
        var height = sourceHeight
        for (target in reduced) {
            target.bind()
            programs.reduce.use()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, input)
            programs.reduce.set("uOutSize", target.width.toFloat(), target.height.toFloat())
            programs.reduce.set("uStep", 0.5f / width, 0.5f / height)
            programs.drawQuad()
            input = target.texture
            width = target.width
            height = target.height
        }

        val (first, second) = passes ?: (Target(width, height) to Target(width, height)).also { passes = it }
        val blur = programs.blur
        blur.use()
        blur.set("uSigma", (sigma / factor).coerceAtLeast(0.1f))
        blur.set("uOutSize", width.toFloat(), height.toFloat())
        first.bind()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, input)
        blur.set("uStep", 1f / width, 0f)
        programs.drawQuad()
        second.bind()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, first.texture)
        blur.set("uStep", 0f, 1f / height)
        programs.drawQuad()

        preparedSigma = sigma
        dirty = false
        return second.texture
    }

    private fun releaseTargets() {
        reduced.forEach(Target::release)
        reduced = emptyList()
        passes?.let {
            it.first.release()
            it.second.release()
        }
        passes = null
        preparedSigma = -1f
        dirty = true
    }

    fun release() {
        releaseTargets()
        if (source != 0) GLES20.glDeleteTextures(1, intArrayOf(source), 0)
        source = 0
        sourceWidth = 0
        sourceHeight = 0
    }
}
