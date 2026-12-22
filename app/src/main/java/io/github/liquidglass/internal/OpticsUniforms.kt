package io.github.liquidglass.internal

import io.github.liquidglass.LiquidGlassStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Shader inputs in pixels, shared by both pipelines so they cannot drift apart. */
internal data class OpticsUniforms(
    val width: Float,
    val height: Float,
    val radius: Float,
    val corner: Float,
    val bezel: Float,
    val thickness: Float,
    val ior: Float,
    val dispersion: Float,
    val saturation: Float,
    val brightness: Float,
    val tintRed: Float,
    val tintGreen: Float,
    val tintBlue: Float,
    val tintAlpha: Float,
    val lightX: Float,
    val lightY: Float,
    val rim: Float,
    val rimWidth: Float,
    val touchX: Float,
    val touchY: Float,
    val touchStrength: Float,
    val blurSigma: Float,
    val merge: MergeShape = MergeShape(),
) {
    /** Passes every uniform to [set] by shader name. */
    inline fun forEach(set: (name: String, values: FloatArray) -> Unit) {
        val second = merge.more.getOrNull(0) ?: PeerBox()
        val third = merge.more.getOrNull(1) ?: PeerBox()
        set("uSize", floatArrayOf(width, height))
        set("uRadius", floatArrayOf(radius))
        set("uCorner", floatArrayOf(corner))
        set("uBezel", floatArrayOf(bezel))
        set("uThickness", floatArrayOf(thickness))
        set("uIor", floatArrayOf(ior))
        set("uDispersion", floatArrayOf(dispersion))
        set("uSaturation", floatArrayOf(saturation))
        set("uBrightness", floatArrayOf(brightness))
        set("uTint", floatArrayOf(tintRed, tintGreen, tintBlue, tintAlpha))
        set("uLight", floatArrayOf(lightX, lightY))
        set("uRim", floatArrayOf(rim))
        set("uRimWidth", floatArrayOf(rimWidth))
        set("uTouch", floatArrayOf(touchX, touchY, touchStrength))
        set("uMerge", floatArrayOf(merge.k))
        set("uPeer", floatArrayOf(merge.x, merge.y, merge.halfWidth, merge.halfHeight))
        set("uPeerRadius", floatArrayOf(merge.radius))
        set("uPeer2", floatArrayOf(second.x, second.y, second.halfWidth, second.halfHeight))
        set("uPeerRadius2", floatArrayOf(second.radius))
        set("uPeer3", floatArrayOf(third.x, third.y, third.halfWidth, third.halfHeight))
        set("uPeerRadius3", floatArrayOf(third.radius))
        set("uShadow", floatArrayOf(merge.shadow))
        set("uShadowSpread", floatArrayOf(merge.shadowSpread))
        set("uPad", floatArrayOf(merge.pad))
    }

    companion object {
        /** Gaussian sigma used by Android's own blur, so both pipelines frost equally. */
        fun sigmaFor(radiusPx: Float): Float = if (radiusPx > 0f) 0.57735f * radiusPx + 0.5f else 0f

        fun from(
            style: LiquidGlassStyle,
            width: Float,
            height: Float,
            density: Float,
            cornerRadiusPx: Float,
            touchX: Float = 0f,
            touchY: Float = 0f,
            touchStrength: Float = 0f,
            merge: MergeShape = MergeShape(),
        ): OpticsUniforms {
            val half = (min(width, height) / 2f).coerceAtLeast(0f)
            val angle = style.lightAngle * PI.toFloat() / 180f
            return OpticsUniforms(
                width = width,
                height = height,
                radius = cornerRadiusPx.coerceIn(0f, half),
                // Capsules and circles keep true circular ends.
                corner = if (cornerRadiusPx >= half) 2f else style.cornerSmoothness,
                bezel = min(style.refractionWidth.value * density, half),
                thickness = min(style.refractionStrength.value * density, half * 1.5f),
                ior = style.refractiveIndex,
                dispersion = style.dispersion,
                saturation = style.saturation,
                brightness = style.brightness,
                tintRed = style.tint.red,
                tintGreen = style.tint.green,
                tintBlue = style.tint.blue,
                tintAlpha = style.tint.alpha,
                lightX = cos(angle),
                lightY = sin(angle),
                rim = style.rimIntensity,
                rimWidth = style.rimWidth.value * density,
                touchX = touchX,
                touchY = touchY,
                touchStrength = touchStrength,
                blurSigma = sigmaFor(style.blurRadius.value * density),
                merge = merge,
            )
        }
    }
}
