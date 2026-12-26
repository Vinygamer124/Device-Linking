package io.github.liquidglass.internal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.liquidglass.LiquidGlassStyle
import kotlin.math.min

/** A soft shadow drawn only outside the shape, so it never darkens the glass. Works on every API. */
internal fun Modifier.liquidShadow(style: LiquidGlassStyle, cornerRadius: Dp): Modifier =
    drawBehind {
        val spread = style.shadowRadius.toPx()
        if (spread <= 0f) return@drawBehind
        val radius = min(cornerRadius.toPx(), size.minDimension / 2f)
        val outline = Path().apply {
            addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius)))
        }
        val steps = 10
        val layer = style.shadowColor.copy(alpha = style.shadowColor.alpha / steps)
        clipPath(outline, ClipOp.Difference) {
            for (step in 1..steps) {
                val grow = spread * step / steps
                drawRoundRect(
                    color = layer,
                    topLeft = Offset(-grow, -grow + spread * 0.35f),
                    size = Size(size.width + grow * 2, size.height + grow * 2),
                    cornerRadius = CornerRadius(radius + grow),
                )
            }
        }
    }

/** The no-sampling surface used by the Tint engine, before the first frame and on GL failure. */
@Composable
internal fun TintGlassLayer(style: LiquidGlassStyle, cornerRadius: Dp, modifier: Modifier) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier
            .background(style.tint.copy(alpha = (style.tint.alpha + 0.5f).coerceAtMost(0.85f)).forTint(), shape)
            .border(1.dp, Color.White.copy(alpha = 0.35f), shape),
    )
}

/** Darkens near-white tints so that white content stays legible without a blur behind it. */
private fun Color.forTint(): Color =
    if (red + green + blue > 2.4f) copy(red = 0.42f, green = 0.45f, blue = 0.52f) else this
