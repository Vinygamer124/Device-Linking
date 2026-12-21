package com.wds.storage.ui.common

import kotlin.math.*

/** Thông số mặc định của webgl.html (liquid-glass, MIT © 2026 Archis Vaze). 1 px CSS = 1 dp. */
object LensSpec {
    const val THICKNESS = 50f
    const val BEZEL = 60f
    const val IOR = 3f
    const val BLUR = 1.5f
    const val SPECULAR = 0.55f
    const val TINT = 0.08f

    /** 16 điểm lấy mẫu của sampleBgBlurred. */
    val TAPS = floatArrayOf(
        -0.94201f, -0.39906f, 0.94558f, -0.76890f, -0.09418f, -0.92938f, 0.34495f, 0.29387f,
        -0.91588f, -0.45771f, -0.81544f, 0.48568f, -0.38277f, -0.56071f, -0.12675f, 0.84686f,
        0.89642f, 0.41254f, 0.18150f, -0.30020f, -0.01445f, -0.16001f, 0.59614f, 0.71118f,
        0.49742f, -0.47280f, 0.80685f, 0.04588f, -0.32490f, -0.03965f, -0.60975f, 0.06566f,
    )
}

/**
 * Bản CPU của fragment shader. Hình học (độ lệch khúc xạ, viền sáng, bóng trong) chỉ tính một lần cho mỗi kích thước;
 * mỗi khung nền mới chỉ còn lấy mẫu. [w], [h] tính bằng điểm ảnh làm việc, [scale] = điểm ảnh làm việc trên 1 dp.
 */
class LensMap(val w: Int, val h: Int, radiusDp: Float, private val scale: Float) {
    private val dx = FloatArray(w * h)
    private val dy = FloatArray(w * h)
    private val mul = FloatArray(w * h)
    private val add = FloatArray(w * h)
    private val alpha = FloatArray(w * h)

    init {
        val hw = w / scale / 2f
        val hh = h / scale / 2f
        val r = min(radiusDp, min(hw, hh))
        val bezel = max(min(LensSpec.BEZEL, r - 1f), 1f)
        fun sd(x: Float, y: Float): Float {
            val qx = abs(x) - hw + r
            val qy = abs(y) - hh + r
            return min(max(qx, qy), 0f) + hypot(max(qx, 0f), max(qy, 0f)) - r
        }
        fun height(t: Float): Float {
            val s = 1f - t
            return max(1f - s * s * s * s, 0f).pow(0.25f)
        }
        fun smooth(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        val lx = 0.5f / hypot(0.5f, 0.7f)
        val ly = -0.7f / hypot(0.5f, 0.7f)
        for (j in 0 until h) for (i in 0 until w) {
            val k = j * w + i
            val px = (i + 0.5f) / scale - hw
            val py = (j + 0.5f) / scale - hh
            val d = sd(px, py)
            val inside = max(-d, 0f)
            val t = (inside / bezel).coerceIn(0f, 1f)
            val ht = height(t)
            val slope = atan((height(min(t + 0.001f, 1f)) - ht) / 0.001f * (LensSpec.THICKNESS / bezel))
            val bent = asin((sin(slope) / LensSpec.IOR).coerceIn(-1f, 1f))
            val shift = ht * LensSpec.THICKNESS * (tan(slope) - tan(bent))
            var gx = sd(px + 0.5f, py) - d
            var gy = sd(px, py + 0.5f) - d
            val len = max(hypot(gx, gy), 0.0001f)
            gx /= len
            gy /= len
            dx[k] = -gx * shift
            dy[k] = -gy * shift

            val rim = abs(gx * lx + gy * ly) * (1f - smooth(0f, bezel * 0.4f, inside))
            val shadow = 1f - smooth(0f, bezel * 0.6f, inside)
            val line = smooth(0f, 2f, inside) * (1f - smooth(2f, 5f, inside))
            mul[k] = 1f - 0.3f * (shadow * 0.3f)
            add[k] = rim.pow(1.5f) * LensSpec.SPECULAR * mul[k] + line * 0.15f * LensSpec.SPECULAR
            alpha[k] = smooth(0f, 1.5f, -d)
        }
    }

    /**
     * [src] là ảnh nền ARGB đục kích thước [sw]×[sh]; ([ox], [oy]) là góc trái trên của kính trong ảnh đó (lấy mẫu ngoài ảnh thì kẹp về mép).
     * Ghi kết quả ARGB (chưa nhân alpha) vào [out].
     */
    fun render(src: IntArray, sw: Int, sh: Int, ox: Float, oy: Float, out: IntArray) {
        val taps = LensSpec.TAPS
        val br = LensSpec.BLUR * scale
        val maxX = (sw - 1).toFloat()
        val maxY = (sh - 1).toFloat()
        for (j in 0 until h) for (i in 0 until w) {
            val k = j * w + i
            if (alpha[k] <= 0f) {
                out[k] = 0
                continue
            }
            val cx = ox + i + dx[k] * scale
            val cy = oy + j + dy[k] * scale
            var r = 0
            var g = 0
            var b = 0
            var n = 0
            while (n < 32) {
                val x = (cx + taps[n] * br).coerceIn(0f, maxX)
                val y = (cy + taps[n + 1] * br).coerceIn(0f, maxY)
                val x0 = x.toInt()
                val y0 = y.toInt()
                val x1 = min(x0 + 1, sw - 1)
                val y1 = min(y0 + 1, sh - 1)
                val fx = ((x - x0) * 256f).toInt()
                val fy = ((y - y0) * 256f).toInt()
                val w00 = (256 - fx) * (256 - fy)
                val w10 = fx * (256 - fy)
                val w01 = (256 - fx) * fy
                val w11 = fx * fy
                val a = src[y0 * sw + x0]
                val c = src[y0 * sw + x1]
                val d = src[y1 * sw + x0]
                val e = src[y1 * sw + x1]
                r += ((a shr 16 and 255) * w00 + (c shr 16 and 255) * w10 + (d shr 16 and 255) * w01 + (e shr 16 and 255) * w11) shr 16
                g += ((a shr 8 and 255) * w00 + (c shr 8 and 255) * w10 + (d shr 8 and 255) * w01 + (e shr 8 and 255) * w11) shr 16
                b += ((a and 255) * w00 + (c and 255) * w10 + (d and 255) * w01 + (e and 255) * w11) shr 16
                n += 2
            }
            fun shade(sum: Int): Int {
                val v = sum / 16f * mul[k] + add[k] * 255f
                // color += spec rồi mới mix với trắng; shader không kẹp trước khi mix.
                return (v + (255f - v) * LensSpec.TINT + 0.5f).toInt().coerceIn(0, 255)
            }
            out[k] = ((alpha[k] * 255f + 0.5f).toInt() shl 24) or (shade(r) shl 16) or (shade(g) shl 8) or shade(b)
        }
    }
}
