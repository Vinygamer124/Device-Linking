package io.github.liquidglass.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassDefaults
import io.github.liquidglass.LiquidGlassState
import io.github.liquidglass.LiquidGlassStyle

/**
 * Glass look drawn with Compose only: tinted fill, a sheen over the upper half and a thin reflective rim.
 * For buttons that sit inside the screen's own source, where a refractive surface cannot be used.
 */
public fun Modifier.liquidGlassFill(shape: Shape, fill: Color, dark: Boolean): Modifier {
    val rim = Color.White.copy(alpha = if (dark) 0.40f else 0.80f)
    val sheen = Color.White.copy(alpha = if (dark) 0.14f else 0.30f)
    return clip(shape).drawWithContent {
        drawRect(Brush.verticalGradient(listOf(fill, fill.copy(alpha = fill.alpha * 0.90f))))
        drawRect(Brush.verticalGradient(listOf(sheen, Color.Transparent), startY = 0f, endY = size.height * 0.55f))
        drawContent()
        drawOutline(
            shape.createOutline(size, layoutDirection, this),
            Brush.linearGradient(
                listOf(rim, rim.copy(alpha = 0.05f), rim.copy(alpha = 0.05f), rim.copy(alpha = rim.alpha * 0.6f)),
                start = Offset.Zero,
                end = Offset(size.width * 0.4f, size.height),
            ),
            style = Stroke(1.dp.toPx()),
        )
    }
}

/**
 * Thumb of a switch or slider. While [glass] is true it is a refractive capsule over [state] (the control's local
 * source); otherwise a white pill with the glass rim.
 */
@Composable
public fun LiquidGlassThumb(state: LiquidGlassState, glass: Boolean, modifier: Modifier = Modifier, dark: Boolean = false) {
    if (glass) {
        LiquidGlass(
            state = state,
            modifier = modifier,
            style = LiquidGlassStyle.Clear.copy(
                blurRadius = 0.dp,
                refractionWidth = 10.dp,
                refractionStrength = 16.dp,
                tint = Color.White.copy(alpha = 0.20f),
                rimIntensity = 0.85f,
                shadowRadius = 5.dp,
            ),
            cornerRadius = LiquidGlassDefaults.Capsule,
        )
    } else {
        Box(modifier.shadow(3.dp, CircleShape, clip = false).liquidGlassFill(CircleShape, Color.White, dark))
    }
}

/**
 * Content of a menu or popup window drawn on glass. Put it inside the popup; [state] belongs to the activity's
 * source. The glass is kept inside the content bounds, with [verticalPadding] above and below the items, so the
 * popup's rectangular clip never cuts its rounded corners.
 */
@Composable
public fun LiquidGlassMenuContent(
    state: LiquidGlassState,
    style: LiquidGlassStyle,
    cornerRadius: Dp = 20.dp,
    verticalPadding: Dp = 8.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Layout(content = {
        LiquidGlass(state = state, style = style, cornerRadius = cornerRadius)
        Column(content = content)
    }) { measurables, constraints ->
        val pad = verticalPadding.roundToPx()
        val body = measurables[1].measure(constraints)
        val back = measurables[0].measure(Constraints.fixed(body.width, body.height + pad * 2))
        layout(body.width, body.height + pad * 2) {
            back.place(0, 0)
            body.place(0, pad)
        }
    }
}
