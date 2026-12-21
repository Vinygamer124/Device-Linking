package io.github.liquidglass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Appearance of a Liquid Glass surface. Every value behaves the same on all supported API levels.
 *
 * @property blurRadius softness of the backdrop seen through the glass; `0.dp` is perfectly clear.
 * @property refractionWidth width of the curved bevel, measured inwards from the edge.
 * @property refractionStrength optical thickness of the glass; larger values bend light further.
 * @property refractiveIndex index of refraction, `1f` disables bending, `1.5f` is window glass.
 * @property dispersion colour fringing inside the bevel, as a fraction of the bend.
 * @property tint colour laid over the backdrop; its alpha is the amount.
 * @property saturation saturation multiplier of the backdrop.
 * @property brightness value added to the backdrop, `-1f..1f`.
 * @property rimIntensity strength of the specular edge light.
 * @property rimWidth thickness of the edge light.
 * @property lightAngle direction of the light in degrees, clockwise from the positive x axis.
 * @property cornerSmoothness superellipse exponent: `2f` is a circular corner, higher is squarer.
 * @property shadowRadius spread of the drop shadow that separates the glass from the backdrop.
 * @property shadowColor colour of the drop shadow.
 * @property contentColor suggested colour for text and icons placed on this glass.
 */
@Immutable
public data class LiquidGlassStyle(
    val blurRadius: Dp = 6.dp,
    val refractionWidth: Dp = 24.dp,
    val refractionStrength: Dp = 36.dp,
    val refractiveIndex: Float = 1.5f,
    val dispersion: Float = 0.06f,
    val tint: Color = Color.White.copy(alpha = 0.12f),
    val saturation: Float = 1.35f,
    val brightness: Float = 0.02f,
    val rimIntensity: Float = 0.55f,
    val rimWidth: Dp = 1.4.dp,
    val lightAngle: Float = -120f,
    val cornerSmoothness: Float = 2.6f,
    val shadowRadius: Dp = 18.dp,
    val shadowColor: Color = Color.Black.copy(alpha = 0.18f),
    val contentColor: Color = Color.White,
) {
    init {
        require(blurRadius.value >= 0f) { "blurRadius must not be negative" }
        require(refractiveIndex >= 1f) { "refractiveIndex must be at least 1" }
        require(cornerSmoothness in 2f..5f) { "cornerSmoothness must be in 2..5" }
        require(rimWidth.value > 0f) { "rimWidth must be positive" }
    }

    public companion object {
        /** Frosted, legible material for bars, cards and sheets. */
        public val Regular: LiquidGlassStyle = LiquidGlassStyle()

        /** Highly transparent material for controls floating over media. */
        public val Clear: LiquidGlassStyle = LiquidGlassStyle(
            blurRadius = 1.5.dp,
            tint = Color.White.copy(alpha = 0.04f),
            saturation = 1.15f,
            brightness = 0f,
        )

        /** Smoked material for light backdrops. */
        public val Dark: LiquidGlassStyle = LiquidGlassStyle(
            blurRadius = 10.dp,
            tint = Color(0xFF0B0D14).copy(alpha = 0.42f),
            brightness = -0.02f,
            rimIntensity = 0.4f,
        )

        /** Coloured material, for primary actions. */
        public fun tinted(color: Color): LiquidGlassStyle =
            Regular.copy(tint = color.copy(alpha = 0.55f))
    }
}

/** Common values for [LiquidGlass]. */
public object LiquidGlassDefaults {
    /** Default corner radius. */
    public val CornerRadius: Dp = 28.dp

    /** A radius larger than any control, which produces a capsule or a circle. */
    public val Capsule: Dp = 1000.dp
}
