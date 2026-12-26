package io.github.liquidglass

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import io.github.liquidglass.internal.rememberMergeMember
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import io.github.liquidglass.internal.OpenGlGlassLayer
import io.github.liquidglass.internal.TintGlassLayer
import io.github.liquidglass.internal.liquidShadow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * A Liquid Glass surface that refracts the content registered on [state].
 *
 * @param state shared with the [liquidGlassSource] behind this surface.
 * @param style the material.
 * @param cornerRadius corner radius, clamped to half of the shorter side.
 * @param interactive grow and light up under the finger.
 * @param onClick makes the surface a button.
 * @param content drawn sharp, on top of the glass.
 */
@Composable
public fun LiquidGlass(
    state: LiquidGlassState,
    modifier: Modifier = Modifier,
    style: LiquidGlassStyle = LiquidGlassStyle.Regular,
    cornerRadius: Dp = LiquidGlassDefaults.CornerRadius,
    interactive: Boolean = false,
    onClick: (() -> Unit)? = null,
    contentAlignment: Alignment = Alignment.Center,
    mergeable: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val press = remember { Animatable(0f) }
    var touch by remember { mutableStateOf(Offset.Zero) }
    val interactionSource = remember { MutableInteractionSource() }

    var outer = modifier
    if (interactive) {
        outer = outer
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        touch = awaitFirstDown(requireUnconsumed = false).position
                        launch { press.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 500f)) }
                        waitForUpOrCancellation()
                        launch { press.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 300f)) }
                    }
                }
            }
            .graphicsLayer {
                val scale = 1f + 0.035f * press.value
                scaleX = scale
                scaleY = scale
            }
    }
    if (onClick != null) {
        outer = outer.clickable(interactionSource, indication = null, role = Role.Button, onClick = onClick)
    }

    val merging = mergeable && state.engine == LiquidGlassEngine.OpenGl
    val member = rememberMergeMember(merging, style, cornerRadius)
    val shadow = if (member.padded) Modifier else Modifier.liquidShadow(style, cornerRadius)

    Box(outer.then(member.anchor).then(shadow), propagateMinConstraints = true) {
        // While merging, the pane grows by a margin so the neck and the shadow have room.
        val backdrop = Modifier.matchParentSize().layout { measurable, constraints ->
            val pad = member.shape.pad.roundToInt()
            val pane = measurable.measure(
                Constraints.fixed(constraints.maxWidth + pad * 2, constraints.maxHeight + pad * 2),
            )
            layout(constraints.maxWidth, constraints.maxHeight) { pane.place(-pad, -pad) }
        }
        val light = { Triple(touch.x, touch.y, press.value.coerceIn(0f, 1f)) }
        when {
            state.engine == LiquidGlassEngine.OpenGl ->
                OpenGlGlassLayer(state, style, cornerRadius, light, backdrop) { member.shape }
            else -> TintGlassLayer(style, cornerRadius, backdrop)
        }
        Box(contentAlignment = contentAlignment, content = content)
    }
}
