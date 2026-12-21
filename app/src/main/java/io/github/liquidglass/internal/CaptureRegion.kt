package io.github.liquidglass.internal

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The part of the source that one glass surface needs, in source pixels. */
internal data class CaptureRegion(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    /** Position of the glass top-left corner inside the region. */
    val originX: Float,
    val originY: Float,
) {
    companion object {
        /** Returns `null` when the glass and the source do not overlap. */
        fun of(
            glassLeft: Float,
            glassTop: Float,
            glassWidth: Int,
            glassHeight: Int,
            sourceWidth: Int,
            sourceHeight: Int,
            blurSigma: Float,
        ): CaptureRegion? {
            val margin = ceil(blurSigma * 3f).toInt()
            val x = glassLeft.roundToInt()
            val y = glassTop.roundToInt()
            if (x >= sourceWidth || y >= sourceHeight || x + glassWidth <= 0 || y + glassHeight <= 0) return null
            val left = max(x - margin, 0)
            val top = max(y - margin, 0)
            val right = min(x + glassWidth + margin, sourceWidth)
            val bottom = min(y + glassHeight + margin, sourceHeight)
            if (right <= left || bottom <= top) return null
            return CaptureRegion(left, top, right - left, bottom - top, (x - left).toFloat(), (y - top).toFloat())
        }
    }
}

/** Resolution divisor for the blur input: 1 (full resolution) until sigma exceeds 16 px. */
internal fun blurReduction(sigma: Float): Int {
    var factor = 1
    while (sigma / factor > 16f && factor < 4) factor *= 2
    return factor
}
